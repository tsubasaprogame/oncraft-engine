package org.oncraft.scene.reflection

import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneValueType

/**
 * Explicit descriptor registry queried by the editor inspector.
 *
 * The registry is immutable and deterministic: [components] preserves
 * registration order and property order is the authoring order. Duplicate ids
 * or malformed descriptors fail at construction instead of producing a broken
 * inspector at runtime.
 */
class SceneReflectionRegistry(
    descriptors: Iterable<SceneComponentDescriptor> = BuiltInSceneDescriptors.all,
) {
    private val ordered: List<SceneComponentDescriptor> = descriptors.toList()
    private val byId: Map<String, SceneComponentDescriptor>

    init {
        val duplicate = ordered.groupBy { it.id }.filterValues { it.size > 1 }.keys.firstOrNull()
        require(duplicate == null) { "Duplicate scene component descriptor: $duplicate" }
        ordered.forEach(::validate)
        byId = ordered.associateBy { it.id }
    }

    fun components(): List<SceneComponentDescriptor> = ordered

    fun component(id: String): SceneComponentDescriptor? = byId[id]

    fun property(componentId: String, propertyName: String): ScenePropertyDescriptor? =
        byId[componentId]?.property(propertyName)

    fun inspectorFields(componentId: String): List<InspectorField> {
        val component = byId[componentId] ?: return emptyList()
        return component.properties.map { InspectorField(component.id, component.displayName, it) }
    }

    /** Distinct editor groups in declaration order. */
    fun groups(componentId: String): List<String> =
        inspectorFields(componentId).map { it.group }.distinct()

    fun defaults(componentId: String): Map<String, ScenePropertyValue> {
        val result = linkedMapOf<String, ScenePropertyValue>()
        inspectorFields(componentId).forEach { field ->
            field.defaultValue?.let { result[field.name] = it }
        }
        return result
    }

    fun defaultValue(componentId: String, propertyName: String): ScenePropertyValue? =
        property(componentId, propertyName)?.defaultValue

    private fun validate(component: SceneComponentDescriptor) {
        require(component.id.isNotBlank()) { "Scene component id must not be blank" }
        val duplicateProperty = component.properties
            .groupBy { it.name }
            .filterValues { it.size > 1 }
            .keys
            .firstOrNull()
        require(duplicateProperty == null) {
            "Duplicate property '${component.id}.$duplicateProperty'"
        }
        component.properties.forEach { descriptor ->
            require(descriptor.name.isNotBlank()) {
                "Property name in component '${component.id}' must not be blank"
            }
            if (descriptor.min != null && descriptor.max != null) {
                require(descriptor.min <= descriptor.max) {
                    "Property '${component.id}.${descriptor.name}' has min > max"
                }
            }
            if (descriptor.step != null) {
                require(descriptor.step > 0.0) {
                    "Property '${component.id}.${descriptor.name}' has non-positive step"
                }
            }
            val defaultValue = descriptor.defaultValue
            if (defaultValue != null) {
                require(descriptor.type.accepts(defaultValue)) {
                    "Default for '${component.id}.${descriptor.name}' does not match ${descriptor.type}"
                }
                if (descriptor.enumValues.isNotEmpty()) {
                    val actual = when (descriptor.type) {
                        SceneValueType.INT -> defaultValue.integer?.toString()
                        SceneValueType.FLOAT -> defaultValue.number?.toString()
                        else -> defaultValue.text
                    }
                    require(actual != null && actual in descriptor.enumValues) {
                        "Default for '${component.id}.${descriptor.name}' is not in enumValues"
                    }
                }
            }
            if (descriptor.type == SceneValueType.ENUM) {
                require(descriptor.enumValues.isNotEmpty()) {
                    "Enum property '${component.id}.${descriptor.name}' has no values"
                }
                require(defaultValue?.text in descriptor.enumValues) {
                    "Enum property '${component.id}.${descriptor.name}' has no valid default"
                }
            }
        }
    }

    companion object {
        fun builtIns(): SceneReflectionRegistry = SceneReflectionRegistry()
    }
}
