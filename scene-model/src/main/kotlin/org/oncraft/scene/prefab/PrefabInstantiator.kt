package org.oncraft.scene.prefab

import org.oncraft.scene.model.SceneAssetIndex
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.SceneIds
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValidator
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.model.SceneVector3
import org.oncraft.scene.reflection.SceneInspector
import org.oncraft.scene.reflection.ScenePropertyDescriptor

/** Deterministic global id of a prefab-local entity for one instance. */
object PrefabIds {
    fun entityId(instanceId: String, localId: String): String =
        "${SceneIds.slug(instanceId).trimEnd('/')}/$localId"
}

/** A per-instance component or transform override on a prefab-local entity. */
data class PrefabOverride(
    /** Local prefab entity id, not the instantiated global id. */
    val entityId: String,
    /** Component id, or [ScenePrefabBinding.TRANSFORM_COMPONENT]. */
    val componentId: String,
    val propertyName: String,
    val value: ScenePropertyValue,
)

/**
 * Everything that distinguishes one insertion from another.
 *
 * [instanceId] is the deterministic seed of every global entity id in this
 * instance. [transform] is composed with the prefab root's authored transform
 * component-wise: positions and Euler rotations add, scales multiply.
 * Explicit [overrides] win over [parameterValues], which win over prefab
 * defaults.
 */
data class PrefabInstanceSpec(
    val instanceId: String,
    val parentId: String? = null,
    val order: Int = 0,
    /** Optional root display name; blank/absent keeps the prefab root name. */
    val name: String? = null,
    val transform: SceneTransform = SceneTransform.IDENTITY,
    val parameterValues: Map<String, ScenePropertyValue> = emptyMap(),
    val overrides: List<PrefabOverride> = emptyList(),
)

/** Created entities plus the local-to-global id mapping. */
data class PrefabInstantiation(
    /** Entities in deterministic prefab order; the root is first. */
    val entities: List<SceneEntity>,
    val rootEntityId: String,
    val entityIds: Map<String, String>,
)

enum class PrefabInstantiationErrorCode {
    BLANK_INSTANCE_ID,
    INVALID_PREFAB,
    UNKNOWN_PARENT,
    INSTANCE_ID_COLLISION,
    UNKNOWN_PARAMETER,
    PARAMETER_TYPE_MISMATCH,
    PARAMETER_OUT_OF_RANGE,
    PARAMETER_ENUM_MISMATCH,
    UNKNOWN_OVERRIDE_TARGET,
    OVERRIDE_TYPE_MISMATCH,
    NON_FINITE_TRANSFORM,
    DOCUMENT_INVALID,
}

data class PrefabInstantiationError(
    val code: PrefabInstantiationErrorCode,
    override val message: String,
) : Exception(message)

sealed interface PrefabInstantiationOutcome {
    data class Instantiated(val result: PrefabInstantiation) : PrefabInstantiationOutcome

    data class Rejected(val error: PrefabInstantiationError) : PrefabInstantiationOutcome
}

/**
 * Deterministically instantiates a [ScenePrefab] into a [SceneDocument].
 *
 * Rules:
 * - ids are `slug(instanceId)/localId`, derived without hashes or random;
 * - every id must be absent from the target document and unique within the
 *   instance, otherwise [PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION];
 * - the root is re-parented to [PrefabInstanceSpec.parentId] (or scene root)
 *   and receives the composed insertion transform; descendants keep their
 *   local transforms and remapped parent ids;
 * - parameter defaults are applied through [ScenePrefabBinding]s, then explicit
 *   parameter values, then [PrefabOverride]s (last wins);
 * - the resulting document is checked with [SceneValidator].
 *
 * This class has no Compose or file-system dependency.
 */
class PrefabInstantiator(
    private val inspector: SceneInspector = SceneInspector(),
) {

    fun instantiate(
        document: SceneDocument,
        prefab: ScenePrefab,
        spec: PrefabInstanceSpec,
        assets: SceneAssetIndex? = null,
    ): PrefabInstantiationOutcome {
        if (spec.instanceId.isBlank()) {
            return reject(
                PrefabInstantiationErrorCode.BLANK_INSTANCE_ID,
                "prefab instance id must not be blank",
            )
        }

        val validation = PrefabValidator.validate(prefab, assets, inspector)
        if (!validation.valid) {
            return reject(
                PrefabInstantiationErrorCode.INVALID_PREFAB,
                "prefab is invalid: ${validation.issues.joinToString("; ")}",
            )
        }

        val canonicalPrefab = prefab.canonical()
        val rootLocalId = canonicalPrefab.rootEntityId
            ?: return reject(
                PrefabInstantiationErrorCode.INVALID_PREFAB,
                "prefab '${prefab.id}' has no root entity",
            )

        if (spec.parentId != null && document.entity(spec.parentId) == null) {
            return reject(
                PrefabInstantiationErrorCode.UNKNOWN_PARENT,
                "insertion parent '${spec.parentId}' does not exist",
            )
        }

        val entityIds = LinkedHashMap<String, String>()
        canonicalPrefab.entities.forEach { entity ->
            entityIds[entity.id] = PrefabIds.entityId(spec.instanceId, entity.id)
        }

        val existingIds = document.entities.mapTo(HashSet()) { it.id }
        entityIds.forEach { (localId, globalId) ->
            if (globalId in existingIds) {
                return reject(
                    PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION,
                    "instance '${spec.instanceId}' would create '$globalId' " +
                        "(local '$localId') which already exists",
                )
            }
        }
        if (entityIds.values.toSet().size != entityIds.size) {
            return reject(
                PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION,
                "instance '${spec.instanceId}' produces duplicate entity ids",
            )
        }

        val parameters = LinkedHashMap<String, ScenePropertyValue>()
        canonicalPrefab.parameters.forEach { parameters[it.name] = it.defaultValue }
        spec.parameterValues.forEach { (name, value) ->
            val parameter = canonicalPrefab.parameter(name)
                ?: return reject(
                    PrefabInstantiationErrorCode.UNKNOWN_PARAMETER,
                    "unknown prefab parameter '$name'",
                )
            validateParameterValue(parameter, value)?.let { return PrefabInstantiationOutcome.Rejected(it) }
            parameters[name] = value
        }

        val states = LinkedHashMap<String, EntityState>()
        canonicalPrefab.entities.forEach { entity ->
            val transform = if (entity.id == rootLocalId) {
                compose(spec.transform, entity.transform)
            } else {
                entity.transform
            }
            states[entity.id] = EntityState(entity, transform)
        }

        canonicalPrefab.bindings.forEach { binding ->
            val value = parameters.getValue(binding.parameter)
            applyBinding(binding, value, states, canonicalPrefab)?.let {
                return PrefabInstantiationOutcome.Rejected(it)
            }
        }

        spec.overrides.forEach { override ->
            applyOverride(override, states)?.let {
                return PrefabInstantiationOutcome.Rejected(it)
            }
        }

        states.values.forEach { state ->
            if (!state.transform.isFinite()) {
                return reject(
                    PrefabInstantiationErrorCode.NON_FINITE_TRANSFORM,
                    "entity '${state.entity.id}' has a non-finite transform after instantiation",
                )
            }
        }

        val entities = canonicalPrefab.entities.map { local ->
            val state = states.getValue(local.id)
            val isRoot = local.id == rootLocalId
            val parentId = when {
                isRoot -> spec.parentId
                local.parentId != null -> entityIds.getValue(local.parentId)
                else -> spec.parentId
            }
            SceneEntity(
                id = entityIds.getValue(local.id),
                name = if (isRoot && !spec.name.isNullOrBlank()) spec.name.trim() else local.name,
                parentId = parentId,
                order = if (isRoot) spec.order else local.order,
                active = local.active,
                layer = local.layer,
                tags = local.tags,
                transform = state.transform,
                components = normalizedComponents(state),
                assets = local.assets.toSortedMap(),
                metadata = local.metadata.toSortedMap(),
            )
        }

        val candidate = document.copy(entities = document.entities + entities)
        val documentValidation = SceneValidator.validate(candidate, assets)
        if (!documentValidation.valid) {
            return reject(
                PrefabInstantiationErrorCode.DOCUMENT_INVALID,
                "instantiated scene is invalid: " +
                    documentValidation.issues.joinToString("; "),
            )
        }

        return PrefabInstantiationOutcome.Instantiated(
            PrefabInstantiation(
                entities = entities,
                rootEntityId = entityIds.getValue(rootLocalId),
                entityIds = entityIds,
            ),
        )
    }

    private class EntityState(
        val entity: ScenePrefabEntity,
        var transform: SceneTransform,
    ) {
        val components: MutableMap<String, SceneComponent> = entity.components
            .mapValuesTo(linkedMapOf()) { (_, component) ->
                component.copy(properties = LinkedHashMap(component.properties))
            }

        fun setProperty(componentId: String, propertyName: String, value: ScenePropertyValue) {
            val component = components[componentId] ?: return
            val properties = LinkedHashMap(component.properties)
            properties[propertyName] = value
            components[componentId] = component.copy(properties = properties)
        }
    }

    private fun applyBinding(
        binding: ScenePrefabBinding,
        value: ScenePropertyValue,
        states: Map<String, EntityState>,
        prefab: ScenePrefab,
    ): PrefabInstantiationError? {
        val state = states[binding.entityId]
            ?: return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
                "binding targets unknown local entity '${binding.entityId}'",
            )

        if (binding.isTransform) {
            return applyTransformChannel(
                state,
                binding.propertyName,
                value,
                "parameter '${binding.parameter}'",
            )
        }

        val parameter = prefab.parameter(binding.parameter)
            ?: return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_PARAMETER,
                "binding references unknown parameter '${binding.parameter}'",
            )
        if (state.components[binding.componentId] == null) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
                "entity '${state.entity.id}' has no component '${binding.componentId}'",
            )
        }
        val descriptor = inspector.field(binding.componentId, binding.propertyName)?.descriptor
        return if (descriptor != null) {
            descriptorValueError(
                descriptor,
                value,
                value.type,
                "parameter '${parameter.name}'",
            ) ?: run {
                state.setProperty(binding.componentId, binding.propertyName, value)
                null
            }
        } else {
            if (!value.isValid() || value.type != parameter.type) {
                PrefabInstantiationError(
                    PrefabInstantiationErrorCode.PARAMETER_TYPE_MISMATCH,
                    "parameter '${parameter.name}' does not match " +
                        "'${binding.componentId}.${binding.propertyName}'",
                )
            } else {
                state.setProperty(binding.componentId, binding.propertyName, value)
                null
            }
        }
    }

    private fun applyOverride(
        override: PrefabOverride,
        states: Map<String, EntityState>,
    ): PrefabInstantiationError? {
        val state = states[override.entityId]
            ?: return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
                "override targets unknown local entity '${override.entityId}'",
            )

        if (override.componentId == ScenePrefabBinding.TRANSFORM_COMPONENT) {
            return applyTransformChannel(
                state,
                override.propertyName,
                override.value,
                "override",
            )
        }

        val component = state.components[override.componentId]
            ?: return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
                "entity '${state.entity.id}' has no component '${override.componentId}'",
            )
        val descriptor = inspector.field(override.componentId, override.propertyName)?.descriptor
        if (descriptor != null) {
            return descriptorValueError(
                descriptor,
                override.value,
                override.value.type,
                "override",
            ) ?: run {
                state.setProperty(override.componentId, override.propertyName, override.value)
                null
            }
        }

        val stored = component.properties[override.propertyName]
        if (stored == null && inspector.component(override.componentId) != null) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
                "component '${override.componentId}' has no property '${override.propertyName}'",
            )
        }
        if (!override.value.isValid() || (stored != null && stored.type != override.value.type)) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
                "override '${override.componentId}.${override.propertyName}' does not match " +
                    override.value.type,
            )
        }
        state.setProperty(override.componentId, override.propertyName, override.value)
        return null
    }

    private fun applyTransformChannel(
        state: EntityState,
        channel: String,
        value: ScenePropertyValue,
        source: String,
    ): PrefabInstantiationError? {
        val vector = value.takeIf { it.type == SceneValueType.VECTOR3 }?.vector
            ?: return PrefabInstantiationError(
                PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
                "$source requires a VECTOR3 transform value, got ${value.type}",
            )
        if (!vector.isFinite()) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.NON_FINITE_TRANSFORM,
                "$source produced a non-finite $channel",
            )
        }
        state.transform = when (channel) {
            "position" -> state.transform.copy(position = vector)
            "rotation" -> state.transform.copy(rotation = vector)
            "scale" -> state.transform.copy(scale = vector)
            else -> return PrefabInstantiationError(
                PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
                "$source targets unknown transform channel '$channel'",
            )
        }
        return null
    }

    private fun validateParameterValue(
        parameter: ScenePrefabParameter,
        value: ScenePropertyValue,
    ): PrefabInstantiationError? {
        if (value.type != parameter.type || !value.isValid()) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.PARAMETER_TYPE_MISMATCH,
                "parameter '${parameter.name}' expects ${parameter.type} but got ${value.type}",
            )
        }
        if (parameter.type == SceneValueType.FLOAT || parameter.type == SceneValueType.INT) {
            val number = value.number
                ?: return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.PARAMETER_TYPE_MISMATCH,
                    "parameter '${parameter.name}' has no numeric value",
                )
            parameter.min?.let { min ->
                if (number < min) {
                    return PrefabInstantiationError(
                        PrefabInstantiationErrorCode.PARAMETER_OUT_OF_RANGE,
                        "parameter '${parameter.name}' must be >= $min",
                    )
                }
            }
            parameter.max?.let { max ->
                if (number > max) {
                    return PrefabInstantiationError(
                        PrefabInstantiationErrorCode.PARAMETER_OUT_OF_RANGE,
                        "parameter '${parameter.name}' must be <= $max",
                    )
                }
            }
            if (parameter.type == SceneValueType.INT && value.integer == null) {
                return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.PARAMETER_TYPE_MISMATCH,
                    "parameter '${parameter.name}' must be an integer",
                )
            }
        }
        if (parameter.enumValues.isNotEmpty()) {
            val actual = enumText(parameter.type, value)
            if (actual == null || actual !in parameter.enumValues) {
                return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.PARAMETER_ENUM_MISMATCH,
                    "parameter '${parameter.name}' must be one of ${parameter.enumValues.joinToString()}",
                )
            }
        }
        return null
    }

    private fun descriptorValueError(
        descriptor: ScenePropertyDescriptor,
        value: ScenePropertyValue,
        expectedType: SceneValueType,
        source: String,
    ): PrefabInstantiationError? {
        if (value.type != expectedType || value.type != descriptor.type) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
                "$source for '${descriptor.name}' expects ${descriptor.type} but got ${value.type}",
            )
        }
        if (!value.isValid()) {
            return PrefabInstantiationError(
                PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
                "$source for '${descriptor.name}' has an invalid ${value.type} payload",
            )
        }
        if (descriptor.type == SceneValueType.FLOAT || descriptor.type == SceneValueType.INT) {
            val number = value.number
                ?: return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
                    "$source for '${descriptor.name}' has no number",
                )
            if (!number.isFinite()) {
                return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.NON_FINITE_TRANSFORM,
                    "$source for '${descriptor.name}' must be finite",
                )
            }
            descriptor.min?.let { min ->
                if (number < min) {
                    return PrefabInstantiationError(
                        PrefabInstantiationErrorCode.PARAMETER_OUT_OF_RANGE,
                        "$source for '${descriptor.name}' must be >= $min",
                    )
                }
            }
            descriptor.max?.let { max ->
                if (number > max) {
                    return PrefabInstantiationError(
                        PrefabInstantiationErrorCode.PARAMETER_OUT_OF_RANGE,
                        "$source for '${descriptor.name}' must be <= $max",
                    )
                }
            }
        }
        if (descriptor.type == SceneValueType.VECTOR3) {
            val vector = value.vector
                ?: return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.OVERRIDE_TYPE_MISMATCH,
                    "$source for '${descriptor.name}' has no vector payload",
                )
            if (!vector.isFinite()) {
                return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.NON_FINITE_TRANSFORM,
                    "$source for '${descriptor.name}' must be finite",
                )
            }
        }
        if (descriptor.enumValues.isNotEmpty()) {
            val actual = enumText(descriptor.type, value)
            if (actual == null || actual !in descriptor.enumValues) {
                return PrefabInstantiationError(
                    PrefabInstantiationErrorCode.PARAMETER_ENUM_MISMATCH,
                    "$source for '${descriptor.name}' must be one of " +
                        descriptor.enumValues.joinToString(),
                )
            }
        }
        return null
    }

    private fun normalizedComponents(state: EntityState): Map<String, SceneComponent> {
        val result = LinkedHashMap<String, SceneComponent>()
        state.components.toSortedMap().forEach { (componentId, component) ->
            val properties = LinkedHashMap<String, ScenePropertyValue>()
            component.properties.toSortedMap().forEach { (propertyName, value) ->
                val descriptor = inspector.field(componentId, propertyName)?.descriptor
                when {
                    descriptor != null -> {
                        if (value == descriptor.defaultValue) return@forEach
                        if (value.type == descriptor.type && value.isValid()) {
                            properties[propertyName] = value
                        }
                    }

                    value.isValid() -> properties[propertyName] = value
                }
            }
            result[componentId] = component.copy(properties = properties)
        }
        return result
    }

    private fun compose(insertion: SceneTransform, local: SceneTransform): SceneTransform =
        SceneTransform(
            position = insertion.position + local.position,
            rotation = insertion.rotation + local.rotation,
            scale = insertion.scale * local.scale,
        )

    private fun enumText(type: SceneValueType, value: ScenePropertyValue): String? = when (type) {
        SceneValueType.INT -> value.integer?.toString()
        SceneValueType.FLOAT -> value.number?.toString()
        SceneValueType.ENUM, SceneValueType.STRING -> value.text
        else -> null
    }

    private fun reject(
        code: PrefabInstantiationErrorCode,
        message: String,
    ): PrefabInstantiationOutcome.Rejected =
        PrefabInstantiationOutcome.Rejected(PrefabInstantiationError(code, message))

    private operator fun SceneVector3.plus(other: SceneVector3): SceneVector3 =
        SceneVector3(x + other.x, y + other.y, z + other.z)

    private operator fun SceneVector3.times(other: SceneVector3): SceneVector3 =
        SceneVector3(x * other.x, y * other.y, z * other.z)
}
