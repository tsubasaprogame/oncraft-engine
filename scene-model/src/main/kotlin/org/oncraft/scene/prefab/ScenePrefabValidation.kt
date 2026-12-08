package org.oncraft.scene.prefab

import org.oncraft.core.asset.AssetRef
import org.oncraft.scene.model.SceneAssetIndex
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.reflection.SceneInspector

/** Machine-readable code of a [PrefabValidationIssue]. */
enum class PrefabIssueCode {
    BLANK_PREFAB_ID,
    BLANK_LOCAL_ENTITY_ID,
    DUPLICATE_LOCAL_ENTITY_ID,
    MISSING_LOCAL_PARENT,
    LOCAL_PARENT_CYCLE,
    MISSING_ROOT,
    ROOT_HAS_PARENT,
    ORPHAN_ENTITY,
    NON_FINITE_TRANSFORM,
    INVALID_PROPERTY_VALUE,
    BLANK_ASSET_REF,
    DANGLING_ASSET_REF,
    BLANK_PARAMETER_NAME,
    DUPLICATE_PARAMETER_NAME,
    INVALID_PARAMETER_DEFAULT,
    INVALID_PARAMETER_RANGE,
    INVALID_PARAMETER_ENUM,
    UNKNOWN_BINDING_PARAMETER,
    UNKNOWN_BINDING_ENTITY,
    UNKNOWN_BINDING_COMPONENT,
    UNKNOWN_BINDING_PROPERTY,
    READ_ONLY_BINDING_PROPERTY,
    BINDING_TYPE_MISMATCH,
    NESTED_PREFABS_UNSUPPORTED,
}

data class PrefabValidationIssue(
    val code: PrefabIssueCode,
    val message: String,
    val entityId: String? = null,
    val parameterName: String? = null,
) {
    override fun toString(): String = buildString {
        append(code.name)
        val scope = entityId ?: parameterName
        if (scope != null) append(" [$scope]")
        append(": ").append(message)
    }
}

data class PrefabValidationResult(val issues: List<PrefabValidationIssue>) {
    val valid: Boolean get() = issues.isEmpty()
}

/**
 * Structural validation of a [ScenePrefab].
 *
 * The validator is independent from the instantiator so a prefab can be
 * checked without a target scene. It checks local parent links, the single-root
 * subtree rule, transforms, typed values, parameter declarations, bindings and
 * asset references. Unknown components remain allowed (plugins may extend a
 * prefab), but a binding to an unknown component must target a stored property.
 */
object PrefabValidator {

    fun validate(
        prefab: ScenePrefab,
        assets: SceneAssetIndex? = null,
        inspector: SceneInspector = SceneInspector(),
    ): PrefabValidationResult {
        val issues = mutableListOf<PrefabValidationIssue>()

        if (prefab.id.isBlank()) {
            issues += PrefabValidationIssue(
                PrefabIssueCode.BLANK_PREFAB_ID,
                "Prefab id must not be blank",
            )
        }

        validateEntities(prefab, assets, issues)
        validateParameters(prefab, issues)
        validateBindings(prefab, inspector, issues)

        prefab.nestedPrefabs.forEach { nested ->
            issues += PrefabValidationIssue(
                PrefabIssueCode.NESTED_PREFABS_UNSUPPORTED,
                "Nested prefab '${nested.prefabId}' is not supported in prefab v1",
            )
        }

        return PrefabValidationResult(issues)
    }

    private fun validateEntities(
        prefab: ScenePrefab,
        assets: SceneAssetIndex?,
        issues: MutableList<PrefabValidationIssue>,
    ) {
        prefab.entities
            .filter { it.id.isBlank() }
            .forEach {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.BLANK_LOCAL_ENTITY_ID,
                    "Prefab entity id must not be blank",
                    entityId = it.id,
                )
            }

        prefab.entities
            .filter { it.id.isNotBlank() }
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .forEach { (id, duplicates) ->
                issues += PrefabValidationIssue(
                    PrefabIssueCode.DUPLICATE_LOCAL_ENTITY_ID,
                    "Local entity id '$id' is used ${duplicates.size} times",
                    entityId = id,
                )
            }

        val byId = prefab.entities
            .filter { it.id.isNotBlank() }
            .associateBy { it.id }

        prefab.entities.forEach { entity ->
            val parentId = entity.parentId
            if (parentId != null) {
                if (parentId.isBlank() || byId[parentId] == null) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.MISSING_LOCAL_PARENT,
                        "Entity '${entity.id}' references missing local parent '$parentId'",
                        entityId = entity.id,
                    )
                } else {
                    val visited = mutableSetOf(entity.id)
                    var cursor: String? = parentId
                    while (cursor != null) {
                        if (!visited.add(cursor)) {
                            issues += PrefabValidationIssue(
                                PrefabIssueCode.LOCAL_PARENT_CYCLE,
                                "Entity '${entity.id}' is part of a local parent cycle",
                                entityId = entity.id,
                            )
                            break
                        }
                        cursor = byId[cursor]?.parentId
                    }
                }
            }

            if (!entity.transform.isFinite()) {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.NON_FINITE_TRANSFORM,
                    "Entity '${entity.id}' has a non-finite transform",
                    entityId = entity.id,
                )
            }

            entity.components.forEach { (componentId, component) ->
                component.properties.forEach { (propertyName, value) ->
                    if (!value.isValid()) {
                        issues += PrefabValidationIssue(
                            PrefabIssueCode.INVALID_PROPERTY_VALUE,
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
                            issues += PrefabValidationIssue(
                                PrefabIssueCode.BLANK_ASSET_REF,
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

        if (prefab.entities.isEmpty()) return

        val rootId = prefab.rootEntityId
        val root = when {
            rootId.isNullOrBlank() -> {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.MISSING_ROOT,
                    "Prefab must declare a non-blank rootEntityId",
                )
                null
            }

            byId[rootId] == null -> {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.MISSING_ROOT,
                    "Root entity '$rootId' does not exist",
                    entityId = rootId,
                )
                null
            }

            else -> byId[rootId]
        }

        if (root == null) return

        if (root.parentId != null) {
            issues += PrefabValidationIssue(
                PrefabIssueCode.ROOT_HAS_PARENT,
                "Root entity '${root.id}' must not have a local parent",
                entityId = root.id,
            )
        }

        prefab.entities.forEach { entity ->
            if (!descendsFrom(entity.id, root.id, byId)) {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.ORPHAN_ENTITY,
                    "Entity '${entity.id}' is not part of the root '${root.id}' subtree; " +
                        "v1 prefabs are single-root",
                    entityId = entity.id,
                )
            }
        }
    }

    private fun descendsFrom(
        entityId: String,
        rootId: String,
        byId: Map<String, ScenePrefabEntity>,
    ): Boolean {
        var cursor: String? = entityId
        val visited = mutableSetOf<String>()
        while (cursor != null) {
            if (cursor == rootId) return true
            if (!visited.add(cursor)) return false
            cursor = byId[cursor]?.parentId
        }
        return false
    }

    private fun validateParameters(
        prefab: ScenePrefab,
        issues: MutableList<PrefabValidationIssue>,
    ) {
        prefab.parameters
            .filter { it.name.isBlank() }
            .forEach {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.BLANK_PARAMETER_NAME,
                    "Prefab parameter name must not be blank",
                )
            }

        prefab.parameters
            .filter { it.name.isNotBlank() }
            .groupBy { it.name }
            .filterValues { it.size > 1 }
            .forEach { (name, duplicates) ->
                issues += PrefabValidationIssue(
                    PrefabIssueCode.DUPLICATE_PARAMETER_NAME,
                    "Parameter '$name' is declared ${duplicates.size} times",
                    parameterName = name,
                )
            }

        prefab.parameters.forEach { parameter ->
            fun issue(code: PrefabIssueCode, message: String) {
                issues += PrefabValidationIssue(code, message, parameterName = parameter.name)
            }

            val value = parameter.defaultValue
            if (value.type != parameter.type || !value.isValid()) {
                issue(
                    PrefabIssueCode.INVALID_PARAMETER_DEFAULT,
                    "Default for '${parameter.name}' must be a valid ${parameter.type}",
                )
                return@forEach
            }

            if (parameter.type == SceneValueType.FLOAT || parameter.type == SceneValueType.INT) {
                val number = value.number
                if (number == null || !number.isFinite()) {
                    issue(
                        PrefabIssueCode.INVALID_PARAMETER_DEFAULT,
                        "Default for '${parameter.name}' must be finite",
                    )
                    return@forEach
                }
                if (parameter.type == SceneValueType.INT && value.integer == null) {
                    issue(
                        PrefabIssueCode.INVALID_PARAMETER_DEFAULT,
                        "Default for '${parameter.name}' must be an integer",
                    )
                    return@forEach
                }
                val min = parameter.min
                val max = parameter.max
                if (min != null && max != null && min > max) {
                    issue(
                        PrefabIssueCode.INVALID_PARAMETER_RANGE,
                        "Parameter '${parameter.name}' has min > max",
                    )
                }
                if (min != null && number < min) {
                    issue(
                        PrefabIssueCode.INVALID_PARAMETER_DEFAULT,
                        "Default for '${parameter.name}' is below min $min",
                    )
                }
                if (max != null && number > max) {
                    issue(
                        PrefabIssueCode.INVALID_PARAMETER_DEFAULT,
                        "Default for '${parameter.name}' is above max $max",
                    )
                }
            }

            val step = parameter.step
            if (step != null && step <= 0.0) {
                issue(
                    PrefabIssueCode.INVALID_PARAMETER_RANGE,
                    "Parameter '${parameter.name}' must have a positive step",
                )
            }

            if (parameter.type == SceneValueType.ENUM && parameter.enumValues.isEmpty()) {
                issue(
                    PrefabIssueCode.INVALID_PARAMETER_ENUM,
                    "Enum parameter '${parameter.name}' has no values",
                )
            }
            if (parameter.enumValues.isNotEmpty()) {
                val actual = enumText(parameter.type, value)
                if (actual == null || actual !in parameter.enumValues) {
                    issue(
                        PrefabIssueCode.INVALID_PARAMETER_DEFAULT,
                        "Default for '${parameter.name}' is not in enumValues",
                    )
                }
            }
        }
    }

    private fun validateBindings(
        prefab: ScenePrefab,
        inspector: SceneInspector,
        issues: MutableList<PrefabValidationIssue>,
    ) {
        val byId = prefab.entities.associateBy { it.id }
        prefab.bindings.forEach { binding ->
            val parameter = prefab.parameter(binding.parameter)
            if (parameter == null) {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.UNKNOWN_BINDING_PARAMETER,
                    "Binding references unknown parameter '${binding.parameter}'",
                    entityId = binding.entityId,
                    parameterName = binding.parameter,
                )
                return@forEach
            }
            val entity = byId[binding.entityId]
            if (entity == null) {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.UNKNOWN_BINDING_ENTITY,
                    "Binding references unknown local entity '${binding.entityId}'",
                    entityId = binding.entityId,
                    parameterName = binding.parameter,
                )
                return@forEach
            }

            if (binding.isTransform) {
                if (binding.propertyName !in ScenePrefabBinding.TRANSFORM_CHANNELS) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.UNKNOWN_BINDING_PROPERTY,
                        "Transform binding '${binding.propertyName}' must be position, rotation or scale",
                        entityId = entity.id,
                        parameterName = binding.parameter,
                    )
                } else if (parameter.type != SceneValueType.VECTOR3) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.BINDING_TYPE_MISMATCH,
                        "Transform binding '${binding.propertyName}' requires a VECTOR3 parameter, " +
                            "'${parameter.name}' is ${parameter.type}",
                        entityId = entity.id,
                        parameterName = binding.parameter,
                    )
                }
                return@forEach
            }

            val component = entity.component(binding.componentId)
            if (component == null) {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.UNKNOWN_BINDING_COMPONENT,
                    "Entity '${entity.id}' has no component '${binding.componentId}'",
                    entityId = entity.id,
                    parameterName = binding.parameter,
                )
                return@forEach
            }

            val descriptor = inspector.field(binding.componentId, binding.propertyName)?.descriptor
            if (descriptor != null) {
                if (!descriptor.writable) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.READ_ONLY_BINDING_PROPERTY,
                        "'${binding.componentId}.${binding.propertyName}' is read-only",
                        entityId = entity.id,
                        parameterName = binding.parameter,
                    )
                }
                if (descriptor.type != parameter.type) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.BINDING_TYPE_MISMATCH,
                        "Binding '${binding.componentId}.${binding.propertyName}' expects " +
                            "${descriptor.type} but parameter '${parameter.name}' is ${parameter.type}",
                        entityId = entity.id,
                        parameterName = binding.parameter,
                    )
                }
            } else if (inspector.component(binding.componentId) != null) {
                issues += PrefabValidationIssue(
                    PrefabIssueCode.UNKNOWN_BINDING_PROPERTY,
                    "Component '${binding.componentId}' has no property '${binding.propertyName}'",
                    entityId = entity.id,
                    parameterName = binding.parameter,
                )
            } else {
                val stored = component.property(binding.propertyName)
                if (stored == null) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.UNKNOWN_BINDING_PROPERTY,
                        "Unknown component '${binding.componentId}' must store " +
                            "'${binding.propertyName}' for a binding to target it",
                        entityId = entity.id,
                        parameterName = binding.parameter,
                    )
                } else if (stored.type != parameter.type) {
                    issues += PrefabValidationIssue(
                        PrefabIssueCode.BINDING_TYPE_MISMATCH,
                        "Binding '${binding.componentId}.${binding.propertyName}' stores " +
                            "${stored.type} but parameter '${parameter.name}' is ${parameter.type}",
                        entityId = entity.id,
                        parameterName = binding.parameter,
                    )
                }
            }
        }
    }

    private fun enumText(type: SceneValueType, value: ScenePropertyValue): String? = when (type) {
        SceneValueType.INT -> value.integer?.toString()
        SceneValueType.FLOAT -> value.number?.toString()
        SceneValueType.ENUM, SceneValueType.STRING -> value.text
        else -> null
    }

    private fun validateAssetRef(
        ref: AssetRef,
        location: String,
        entityId: String,
        assets: SceneAssetIndex?,
        issues: MutableList<PrefabValidationIssue>,
    ) {
        if (!ref.hasCustom && !ref.hasStandard) {
            issues += PrefabValidationIssue(
                PrefabIssueCode.BLANK_ASSET_REF,
                "Asset reference at $location has no custom or standard value",
                entityId = entityId,
            )
            return
        }
        if (assets != null && !assets.contains(ref)) {
            issues += PrefabValidationIssue(
                PrefabIssueCode.DANGLING_ASSET_REF,
                "Asset reference at $location does not resolve: " + (ref.custom ?: ref.standard),
                entityId = entityId,
            )
        }
    }
}
