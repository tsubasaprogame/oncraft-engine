package org.oncraft.editor.edit

import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneAssetIndex
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.SceneFormat
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneValidator
import org.oncraft.scene.model.SceneVector3
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.prefab.PrefabInstanceSpec
import org.oncraft.scene.prefab.PrefabInstantiationErrorCode
import org.oncraft.scene.prefab.PrefabInstantiationOutcome
import org.oncraft.scene.prefab.PrefabInstantiator
import org.oncraft.scene.prefab.ScenePrefab
import org.oncraft.scene.reflection.BuiltInSceneDescriptors
import org.oncraft.scene.reflection.SceneInspector
import org.oncraft.scene.reflection.ScenePropertyDescriptor
import org.oncraft.editor.edit.SceneEditCommand.RenameEntity
import org.oncraft.editor.edit.SceneEditCommand.SetEntityActive
import org.oncraft.editor.edit.SceneEditCommand.SetProperty
import org.oncraft.editor.edit.SceneEditCommand.SetTransform
import org.oncraft.editor.edit.SceneEditCommand.InsertPrefab

/**
 * Machine-readable reason an edit or save was rejected.
 *
 * The session never throws for authoring mistakes: every command returns
 * [SceneEditOutcome.Rejected] with one of these codes and the document is left
 * byte-for-byte identical to the previous state.
 */
enum class SceneEditErrorCode {
    UNKNOWN_ENTITY,
    UNKNOWN_COMPONENT,
    UNKNOWN_PROPERTY,
    READ_ONLY_FIELD,
    BLANK_NAME,
    INVALID_TYPE,
    NON_FINITE_VALUE,
    OUT_OF_RANGE,
    INVALID_ENUM,
    DOCUMENT_INVALID,
    NOTHING_TO_UNDO,
    NOTHING_TO_REDO,
    READ_ONLY_DOCUMENT,
    NO_SAVE_TARGET,
    SAVE_FAILED,
    BLANK_INSTANCE_ID,
    INVALID_PREFAB,
    PREFAB_INSTANCE_COLLISION,
    PREFAB_PARAMETER_INVALID,
    PREFAB_OVERRIDE_INVALID,
}

data class SceneEditError(
    val code: SceneEditErrorCode,
    override val message: String,
    val entityId: String? = null,
    val componentId: String? = null,
    val propertyName: String? = null,
) : Exception(message)

sealed interface SceneEditOutcome {
    data class Applied(val document: SceneDocument) : SceneEditOutcome

    data class Rejected(val error: SceneEditError) : SceneEditOutcome
}

sealed interface SceneSaveOutcome {
    data class Saved(val path: Path, val document: SceneDocument) : SceneSaveOutcome

    data class Failed(val error: SceneEditError) : SceneSaveOutcome
}

/** Which local transform channel a [SetTransform] command replaces. */
enum class TransformChannel(val propertyName: String) {
    POSITION("position"),
    ROTATION("rotation"),
    SCALE("scale"),
}

/**
 * One undoable authoring operation.
 *
 * Commands are plain data: validation happens in [SceneEditSession.execute] so
 * a command can never partially update a document. The same command instance is
 * safe to retry after a rejection.
 */
sealed interface SceneEditCommand {
    data class SetTransform(
        val entityId: String,
        val channel: TransformChannel,
        val value: SceneVector3,
    ) : SceneEditCommand

    data class SetProperty(
        val entityId: String,
        val componentId: String,
        val propertyName: String,
        val value: ScenePropertyValue,
    ) : SceneEditCommand

    data class RenameEntity(
        val entityId: String,
        val name: String,
    ) : SceneEditCommand

    data class SetEntityActive(
        val entityId: String,
        val active: Boolean,
    ) : SceneEditCommand

    /**
     * Insert every entity of [prefab] as one atomic, undoable operation.
     *
     * The instantiator computes globally unique ids from [PrefabInstanceSpec.instanceId]
     * and validates the resulting document before the session publishes it.
     */
    data class InsertPrefab(
        val prefab: ScenePrefab,
        val spec: PrefabInstanceSpec,
    ) : SceneEditCommand
}

/**
 * Copy-on-write editing session over an immutable [SceneDocument].
 *
 * - Every command validates through the reflection descriptors and the scene
 *   validator before a new document is published.
 * - Only the affected entity (and component map) is copied; entity order is
 *   preserved and the previous document is never mutated.
 * - Undo/redo keeps bounded snapshots ([historyLimit], default 100).
 * - Saving delegates to [SceneDocumentService.save], which writes a temporary
 *   sibling and atomically replaces the target. A bundled classpath document is
 *   read-only: commands and save are rejected before any file is touched.
 *
 * This class deliberately has no Compose dependency; the editor UI observes it
 * through [org.oncraft.editor.state.EditorUiState].
 */
class SceneEditSession(
    initialDocument: SceneDocument,
    private val service: SceneDocumentService = SceneDocumentService(),
    private val path: Path? = null,
    private val readOnlyReason: String? = null,
    private val assets: SceneAssetIndex? = null,
    private val historyLimit: Int = DEFAULT_HISTORY_LIMIT,
    val inspector: SceneInspector = SceneInspector(),
    private val instantiator: PrefabInstantiator = PrefabInstantiator(),
) {
    init {
        require(historyLimit > 0) { "historyLimit must be positive" }
    }

    /** Bundled/classpath scenes pass a reason and stay completely read-only. */
    val editable: Boolean = readOnlyReason == null

    private var current: SceneDocument = initialDocument
    private var saved: SceneDocument = initialDocument
    private val undoStack = ArrayDeque<SceneDocument>()
    private val redoStack = ArrayDeque<SceneDocument>()

    var revision: Long = 0L
        private set

    val document: SceneDocument get() = current

    /** The document as last loaded or successfully saved. */
    val baseline: SceneDocument get() = saved

    val canUndo: Boolean get() = undoStack.isNotEmpty()

    val canRedo: Boolean get() = redoStack.isNotEmpty()

    val undoDepth: Int get() = undoStack.size

    val redoDepth: Int get() = redoStack.size

    /** True when the published document differs from the last saved state. */
    val dirty: Boolean get() = current != saved

    val saveTarget: Path? = if (readOnlyReason == null) path?.takeIf(::isWritableFile) else null

    val saveEnabled: Boolean get() = editable && saveTarget != null

    /** Human-readable reason the Save action is disabled; null when enabled. */
    val saveBlockedReason: String? = when {
        readOnlyReason != null -> readOnlyReason
        path == null -> "scene has no writable file path"
        !isRegularFile(path) -> "scene path is not a regular file: $path"
        !isWritableFile(path) -> "scene file is not writable: $path"
        else -> null
    }

    fun entity(entityId: String): SceneEntity? = current.entity(entityId)

    fun currentValue(
        entityId: String,
        componentId: String,
        propertyName: String,
    ): ScenePropertyValue? = current.entity(entityId)
        ?.let { inspector.currentValue(it, componentId, propertyName) }

    fun execute(command: SceneEditCommand): SceneEditOutcome {
        if (!editable) {
            return SceneEditOutcome.Rejected(
                SceneEditError(
                    SceneEditErrorCode.READ_ONLY_DOCUMENT,
                    readOnlyReason ?: "scene document is read-only",
                ),
            )
        }
        val candidate = when (command) {
            is SetTransform -> applyTransform(command)
            is SetProperty -> applyProperty(command)
            is RenameEntity -> applyRename(command)
            is SetEntityActive -> applyActive(command)
            is InsertPrefab -> applyInsertPrefab(command)
        }
        candidate.error?.let { return SceneEditOutcome.Rejected(it) }
        val next = candidate.document ?: return SceneEditOutcome.Rejected(
            SceneEditError(SceneEditErrorCode.DOCUMENT_INVALID, "Scene command produced no document"),
        )

        validationError(next)?.let { return SceneEditOutcome.Rejected(it) }

        if (next != current) {
            pushUndo(current)
            redoStack.clear()
            current = next
            revision++
        }
        return SceneEditOutcome.Applied(current)
    }

    fun undo(): SceneEditOutcome {
        if (!editable) return SceneEditOutcome.Rejected(readOnlyError())
        val previous = undoStack.pollLast()
            ?: return SceneEditOutcome.Rejected(
                SceneEditError(SceneEditErrorCode.NOTHING_TO_UNDO, "nothing to undo"),
            )
        redoStack.addLast(current)
        current = previous
        revision++
        return SceneEditOutcome.Applied(current)
    }

    fun redo(): SceneEditOutcome {
        if (!editable) return SceneEditOutcome.Rejected(readOnlyError())
        val next = redoStack.pollLast()
            ?: return SceneEditOutcome.Rejected(
                SceneEditError(SceneEditErrorCode.NOTHING_TO_REDO, "nothing to redo"),
            )
        pushUndo(current)
        current = next
        revision++
        return SceneEditOutcome.Applied(current)
    }

    /**
     * Discard every in-memory change and return to the loaded/saved document.
     * History is cleared because the reverted state is the new root.
     */
    fun revertAll(): SceneEditOutcome {
        if (!editable) return SceneEditOutcome.Rejected(readOnlyError())
        if (current != saved) {
            current = saved
            revision++
        }
        undoStack.clear()
        redoStack.clear()
        return SceneEditOutcome.Applied(current)
    }

    fun save(): SceneSaveOutcome {
        if (!editable) {
            return SceneSaveOutcome.Failed(readOnlyError())
        }
        val target = saveTarget
            ?: return SceneSaveOutcome.Failed(
                SceneEditError(
                    SceneEditErrorCode.NO_SAVE_TARGET,
                    saveBlockedReason ?: "scene has no writable file path",
                ),
            )
        return when (val result = service.save(target, current, assets)) {
            is Result.Success -> {
                val persisted = current.copy(version = SceneFormat.CURRENT_VERSION).canonical()
                current = persisted
                saved = persisted
                revision++
                SceneSaveOutcome.Saved(target, persisted)
            }

            is Result.Failure -> SceneSaveOutcome.Failed(
                SceneEditError(
                    SceneEditErrorCode.SAVE_FAILED,
                    result.error.message ?: "Scene save failed",
                ),
            )
        }
    }

    // === command application ===

    private data class Candidate(
        val document: SceneDocument? = null,
        val error: SceneEditError? = null,
    )

    private fun applyTransform(command: SetTransform): Candidate {
        val entity = current.entity(command.entityId) ?: return Candidate(error = unknownEntity(command.entityId))
        if (!command.value.isFinite()) {
            return Candidate(
                error = SceneEditError(
                    SceneEditErrorCode.NON_FINITE_VALUE,
                    "transform ${command.channel.propertyName} must be finite",
                    entityId = command.entityId,
                    componentId = BuiltInSceneDescriptors.TRANSFORM,
                    propertyName = command.channel.propertyName,
                ),
            )
        }
        val descriptor = inspector.field(BuiltInSceneDescriptors.TRANSFORM, command.channel.propertyName)
            ?.descriptor
            ?: return Candidate(error = unknownProperty(command.entityId, BuiltInSceneDescriptors.TRANSFORM, command.channel.propertyName))
        rangeError(descriptor, command.value, command.entityId)?.let { return Candidate(error = it) }

        val transform = when (command.channel) {
            TransformChannel.POSITION -> entity.transform.copy(position = command.value)
            TransformChannel.ROTATION -> entity.transform.copy(rotation = command.value)
            TransformChannel.SCALE -> entity.transform.copy(scale = command.value)
        }
        return Candidate(document = current.replaceEntity(entity.copy(transform = transform)))
    }

    private fun applyProperty(command: SetProperty): Candidate {
        val entity = current.entity(command.entityId) ?: return Candidate(error = unknownEntity(command.entityId))
        val field = inspector.field(command.componentId, command.propertyName)
            ?: return Candidate(error = unknownProperty(command.entityId, command.componentId, command.propertyName))
        val descriptor = field.descriptor
        if (!descriptor.writable) {
            return Candidate(
                error = SceneEditError(
                    SceneEditErrorCode.READ_ONLY_FIELD,
                    "'${command.componentId}.${command.propertyName}' is not writable",
                    entityId = command.entityId,
                    componentId = command.componentId,
                    propertyName = command.propertyName,
                ),
            )
        }

        valueError(descriptor, command.value, command.entityId, command.componentId)?.let {
            return Candidate(error = it)
        }

        if (command.componentId == BuiltInSceneDescriptors.TRANSFORM) {
            if (command.value.type != SceneValueType.VECTOR3) {
                return Candidate(
                    error = typeError(command, "transform '${command.propertyName}' requires VECTOR3"),
                )
            }
            val vector = command.value.vector ?: return Candidate(
                error = typeError(command, "transform '${command.propertyName}' has no vector payload"),
            )
            val transform = when (command.propertyName) {
                "position" -> entity.transform.copy(position = vector)
                "rotation" -> entity.transform.copy(rotation = vector)
                "scale" -> entity.transform.copy(scale = vector)
                else -> return Candidate(
                    error = unknownProperty(command.entityId, command.componentId, command.propertyName),
                )
            }
            return Candidate(document = current.replaceEntity(entity.copy(transform = transform)))
        }

        val component = entity.components[command.componentId]
            ?: return Candidate(error = unknownComponent(command.entityId, command.componentId))

        val properties = LinkedHashMap(component.properties)
        if (command.value == descriptor.defaultValue) {
            properties.remove(command.propertyName)
        } else {
            properties[command.propertyName] = command.value
        }
        val updatedComponent = component.copy(properties = properties)
        val components = LinkedHashMap(entity.components)
        components[command.componentId] = updatedComponent
        return Candidate(
            document = current.replaceEntity(entity.copy(components = components)),
        )
    }

    private fun applyRename(command: RenameEntity): Candidate {
        val entity = current.entity(command.entityId) ?: return Candidate(error = unknownEntity(command.entityId))
        val name = command.name.trim()
        if (name.isBlank()) {
            return Candidate(
                error = SceneEditError(
                    SceneEditErrorCode.BLANK_NAME,
                    "entity name must not be blank",
                    entityId = command.entityId,
                ),
            )
        }
        return Candidate(document = current.replaceEntity(entity.copy(name = name)))
    }

    private fun applyActive(command: SetEntityActive): Candidate {
        val entity = current.entity(command.entityId) ?: return Candidate(error = unknownEntity(command.entityId))
        return Candidate(document = current.replaceEntity(entity.copy(active = command.active)))
    }

    private fun applyInsertPrefab(command: InsertPrefab): Candidate {
        return when (
            val outcome = instantiator.instantiate(
                document = current,
                prefab = command.prefab,
                spec = command.spec,
                assets = assets,
            )
        ) {
            is PrefabInstantiationOutcome.Instantiated -> Candidate(
                document = current.copy(entities = current.entities + outcome.result.entities),
            )

            is PrefabInstantiationOutcome.Rejected -> Candidate(
                error = SceneEditError(
                    code = outcome.error.code.toEditCode(),
                    message = outcome.error.message,
                    entityId = if (
                        outcome.error.code == PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION
                    ) {
                        command.spec.instanceId
                    } else {
                        null
                    },
                ),
            )
        }
    }

    private fun PrefabInstantiationErrorCode.toEditCode(): SceneEditErrorCode = when (this) {
        PrefabInstantiationErrorCode.BLANK_INSTANCE_ID -> SceneEditErrorCode.BLANK_INSTANCE_ID
        PrefabInstantiationErrorCode.INVALID_PREFAB -> SceneEditErrorCode.INVALID_PREFAB
        PrefabInstantiationErrorCode.UNKNOWN_PARENT -> SceneEditErrorCode.UNKNOWN_ENTITY
        PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION -> SceneEditErrorCode.PREFAB_INSTANCE_COLLISION
        PrefabInstantiationErrorCode.UNKNOWN_PARAMETER,
        PrefabInstantiationErrorCode.PARAMETER_TYPE_MISMATCH,
        PrefabInstantiationErrorCode.PARAMETER_OUT_OF_RANGE,
        PrefabInstantiationErrorCode.PARAMETER_ENUM_MISMATCH,
        -> SceneEditErrorCode.PREFAB_PARAMETER_INVALID

        PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
        PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
        -> SceneEditErrorCode.PREFAB_OVERRIDE_INVALID

        PrefabInstantiationErrorCode.NON_FINITE_TRANSFORM -> SceneEditErrorCode.NON_FINITE_VALUE
        PrefabInstantiationErrorCode.DOCUMENT_INVALID -> SceneEditErrorCode.DOCUMENT_INVALID
    }

    // === validation ===

    private fun valueError(
        descriptor: ScenePropertyDescriptor,
        value: ScenePropertyValue,
        entityId: String,
        componentId: String,
    ): SceneEditError? {
        fun error(code: SceneEditErrorCode, message: String) = SceneEditError(
            code,
            message,
            entityId = entityId,
            componentId = componentId,
            propertyName = descriptor.name,
        )

        if (value.type != descriptor.type) {
            return error(
                SceneEditErrorCode.INVALID_TYPE,
                "'${descriptor.name}' expects ${descriptor.type} but got ${value.type}",
            )
        }
        if (!value.isValid()) {
            return error(
                SceneEditErrorCode.INVALID_TYPE,
                "'${descriptor.name}' has a payload that does not match ${descriptor.type}",
            )
        }

        val enumValues = descriptor.enumValues
        if (enumValues.isNotEmpty()) {
            val actual = when (descriptor.type) {
                SceneValueType.INT -> value.integer?.toString()
                SceneValueType.FLOAT -> value.number?.toString()
                SceneValueType.ENUM, SceneValueType.STRING -> value.text
                else -> null
            }
            if (actual == null || actual !in enumValues) {
                return error(
                    SceneEditErrorCode.INVALID_ENUM,
                    "'${descriptor.name}' must be one of ${enumValues.joinToString()}",
                )
            }
        }

        if (descriptor.type == SceneValueType.FLOAT || descriptor.type == SceneValueType.INT) {
            val number = value.number
                ?: return error(SceneEditErrorCode.INVALID_TYPE, "'${descriptor.name}' has no number")
            if (!number.isFinite()) {
                return error(
                    SceneEditErrorCode.NON_FINITE_VALUE,
                    "'${descriptor.name}' must be finite",
                )
            }
            val min = descriptor.min
            if (min != null && number < min) {
                return error(
                    SceneEditErrorCode.OUT_OF_RANGE,
                    "'${descriptor.name}' must be >= $min",
                )
            }
            val max = descriptor.max
            if (max != null && number > max) {
                return error(
                    SceneEditErrorCode.OUT_OF_RANGE,
                    "'${descriptor.name}' must be <= $max",
                )
            }
        }

        if (descriptor.type == SceneValueType.VECTOR3) {
            val vector = value.vector
                ?: return error(SceneEditErrorCode.INVALID_TYPE, "'${descriptor.name}' has no vector payload")
            if (!vector.isFinite()) {
                return error(
                    SceneEditErrorCode.NON_FINITE_VALUE,
                    "'${descriptor.name}' must be finite",
                )
            }
            rangeError(descriptor, vector, entityId)?.let { return it }
        }
        return null
    }

    private fun rangeError(
        descriptor: ScenePropertyDescriptor,
        vector: SceneVector3,
        entityId: String,
    ): SceneEditError? {
        val components = listOf(vector.x, vector.y, vector.z)
        val min = descriptor.min
        if (min != null && components.any { it < min }) {
            return SceneEditError(
                SceneEditErrorCode.OUT_OF_RANGE,
                "'${descriptor.name}' must be >= $min",
                entityId = entityId,
                propertyName = descriptor.name,
            )
        }
        val max = descriptor.max
        if (max != null && components.any { it > max }) {
            return SceneEditError(
                SceneEditErrorCode.OUT_OF_RANGE,
                "'${descriptor.name}' must be <= $max",
                entityId = entityId,
                propertyName = descriptor.name,
            )
        }
        return null
    }

    private fun validationError(candidate: SceneDocument): SceneEditError? {
        val result = SceneValidator.validate(candidate, assets)
        if (result.valid) return null
        val first = result.issues.first()
        return SceneEditError(
            SceneEditErrorCode.DOCUMENT_INVALID,
            "scene document became invalid: ${result.issues.joinToString("; ")}",
            entityId = first.entityId,
        )
    }

    // === helpers ===

    private fun pushUndo(document: SceneDocument) {
        undoStack.addLast(document)
        while (undoStack.size > historyLimit) undoStack.removeFirst()
    }

    private fun SceneDocument.replaceEntity(updated: SceneEntity): SceneDocument {
        val index = entities.indexOfFirst { it.id == updated.id }
        if (index < 0) return this
        val copy = entities.toMutableList()
        copy[index] = updated
        return copy(entities = copy)
    }

    private fun unknownEntity(entityId: String) = SceneEditError(
        SceneEditErrorCode.UNKNOWN_ENTITY,
        "entity '$entityId' does not exist",
        entityId = entityId,
    )

    private fun unknownComponent(entityId: String, componentId: String) = SceneEditError(
        SceneEditErrorCode.UNKNOWN_COMPONENT,
        "entity '$entityId' has no component '$componentId'",
        entityId = entityId,
        componentId = componentId,
    )

    private fun unknownProperty(entityId: String, componentId: String, propertyName: String) = SceneEditError(
        SceneEditErrorCode.UNKNOWN_PROPERTY,
        "component '$componentId' has no property '$propertyName'",
        entityId = entityId,
        componentId = componentId,
        propertyName = propertyName,
    )

    private fun typeError(command: SetProperty, message: String) = SceneEditError(
        SceneEditErrorCode.INVALID_TYPE,
        message,
        entityId = command.entityId,
        componentId = command.componentId,
        propertyName = command.propertyName,
    )

    private fun readOnlyError() = SceneEditError(
        SceneEditErrorCode.READ_ONLY_DOCUMENT,
        readOnlyReason ?: "scene document is read-only",
    )

    private fun isRegularFile(path: Path): Boolean = runCatching { Files.isRegularFile(path) }.getOrDefault(false)

    private fun isWritableFile(path: Path): Boolean =
        runCatching { Files.isRegularFile(path) && Files.isWritable(path) }.getOrDefault(false)

    companion object {
        const val DEFAULT_HISTORY_LIMIT: Int = 100
    }
}
