package org.oncraft.scene.model

import org.oncraft.core.asset.AssetRef
import java.nio.file.Files
import java.nio.file.Path

/** Machine-readable code of a [SceneValidationIssue]. */
enum class SceneIssueCode {
    BLANK_DOCUMENT_ID,
    BLANK_ENTITY_ID,
    DUPLICATE_ENTITY_ID,
    MISSING_PARENT,
    PARENT_CYCLE,
    MISSING_PLAYER_START,
    NON_FINITE_TRANSFORM,
    INVALID_PROPERTY_VALUE,
    BLANK_ASSET_REF,
    DANGLING_ASSET_REF,
}

data class SceneValidationIssue(
    val code: SceneIssueCode,
    val message: String,
    val entityId: String? = null,
) {
    override fun toString(): String =
        if (entityId != null) "${code.name} [$entityId]: $message" else "${code.name}: $message"
}

data class SceneValidationResult(val issues: List<SceneValidationIssue>) {
    val valid: Boolean get() = issues.isEmpty()
}

/**
 * Optional asset lookup used for dangling-reference checks.
 *
 * A scene document cannot know where a project stores its assets. The editor
 * supplies an index when it has one; unit tests and headless tools can use
 * [ANY] to skip existence checks while still rejecting blank references.
 */
fun interface SceneAssetIndex {
    fun contains(ref: AssetRef): Boolean

    companion object {
        val ANY: SceneAssetIndex = SceneAssetIndex { true }
    }
}

/** Checks `custom` first, then `standard`, relative to an asset root. */
class FilesystemSceneAssetIndex(private val root: Path) : SceneAssetIndex {
    override fun contains(ref: AssetRef): Boolean {
        val key = ref.custom?.takeIf { it.isNotBlank() }
            ?: ref.standard?.takeIf { it.isNotBlank() }
            ?: return false
        return Files.exists(root.resolve(key))
    }
}

/**
 * Structural validation of a scene document.
 *
 * The validator is deliberately independent from the reflection registry:
 * unknown components are allowed because plugins may extend a scene, but known
 * properties must still carry a well-formed typed value.
 */
object SceneValidator {

    fun validate(
        document: SceneDocument,
        assets: SceneAssetIndex? = null,
    ): SceneValidationResult {
        val issues = mutableListOf<SceneValidationIssue>()

        if (document.id.isBlank()) {
            issues += SceneValidationIssue(
                SceneIssueCode.BLANK_DOCUMENT_ID,
                "Scene document id must not be blank",
            )
        }

        document.entities
            .filter { it.id.isBlank() }
            .forEach {
                issues += SceneValidationIssue(
                    SceneIssueCode.BLANK_ENTITY_ID,
                    "Scene entity id must not be blank",
                    entityId = it.id,
                )
            }

        document.entities
            .filter { it.id.isNotBlank() }
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .forEach { (id, duplicates) ->
                issues += SceneValidationIssue(
                    SceneIssueCode.DUPLICATE_ENTITY_ID,
                    "Entity id '$id' is used ${duplicates.size} times",
                    entityId = id,
                )
            }

        val byId = document.entities
            .filter { it.id.isNotBlank() }
            .associateBy { it.id }

        document.entities.forEach { entity ->
            val parentId = entity.parentId
            if (parentId != null) {
                if (parentId.isBlank() || byId[parentId] == null) {
                    issues += SceneValidationIssue(
                        SceneIssueCode.MISSING_PARENT,
                        "Entity '${entity.id}' references missing parent '$parentId'",
                        entityId = entity.id,
                    )
                } else {
                    val visited = mutableSetOf(entity.id)
                    var cursor: String? = parentId
                    while (cursor != null) {
                        if (!visited.add(cursor)) {
                            issues += SceneValidationIssue(
                                SceneIssueCode.PARENT_CYCLE,
                                "Entity '${entity.id}' is part of a parent cycle",
                                entityId = entity.id,
                            )
                            break
                        }
                        cursor = byId[cursor]?.parentId
                    }
                }
            }

            if (!entity.transform.isFinite()) {
                issues += SceneValidationIssue(
                    SceneIssueCode.NON_FINITE_TRANSFORM,
                    "Entity '${entity.id}' has a non-finite transform",
                    entityId = entity.id,
                )
            }

            entity.components.forEach { (componentId, component) ->
                component.properties.forEach { (propertyName, value) ->
                    if (!value.isValid()) {
                        issues += SceneValidationIssue(
                            SceneIssueCode.INVALID_PROPERTY_VALUE,
                            "Property '$componentId.$propertyName' does not match its declared type ${value.type}",
                            entityId = entity.id,
                        )
                    }
                }
            }

            entity.assets.forEach { (slot, ref) ->
                validateAssetRef(ref, "entity asset '$slot'", entity.id, assets, issues)
            }

            entity.components.forEach { (componentId, component) ->
                component.properties.forEach { (propertyName, value) ->
                    if (value.type == SceneValueType.ASSET) {
                        val ref = value.assetRef
                        if (ref == null || (!ref.hasCustom && !ref.hasStandard)) {
                            issues += SceneValidationIssue(
                                SceneIssueCode.BLANK_ASSET_REF,
                                "Asset property '$componentId.$propertyName' has no custom or standard reference",
                                entityId = entity.id,
                            )
                        } else {
                            validateAssetRef(
                                ref,
                                "property '$componentId.$propertyName'",
                                entity.id,
                                assets,
                                issues,
                            )
                        }
                    }
                }
            }
        }

        document.metadata.playerStartEntityId?.let { startId ->
            if (byId[startId] == null) {
                issues += SceneValidationIssue(
                    SceneIssueCode.MISSING_PLAYER_START,
                    "Metadata references missing player start entity '$startId'",
                )
            }
        }

        return SceneValidationResult(issues)
    }

    private fun validateAssetRef(
        ref: AssetRef,
        location: String,
        entityId: String,
        assets: SceneAssetIndex?,
        issues: MutableList<SceneValidationIssue>,
    ) {
        if (!ref.hasCustom && !ref.hasStandard) {
            issues += SceneValidationIssue(
                SceneIssueCode.BLANK_ASSET_REF,
                "Asset reference at $location has no custom or standard value",
                entityId = entityId,
            )
            return
        }
        if (assets != null && !assets.contains(ref)) {
            issues += SceneValidationIssue(
                SceneIssueCode.DANGLING_ASSET_REF,
                "Asset reference at $location does not resolve: " +
                    (ref.custom ?: ref.standard),
                entityId = entityId,
            )
        }
    }
}
