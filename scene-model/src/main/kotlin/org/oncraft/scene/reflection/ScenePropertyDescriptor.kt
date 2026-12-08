package org.oncraft.scene.reflection

import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneValueType

/**
 * Editor-facing description of one scene property.
 *
 * These descriptors are authored explicitly (a KSP processor can generate the
 * same shape later); the inspector does not read JVM annotations or use
 * runtime reflection. [readable]/[writable] describe the editor contract, not
 * JSON serialization: a read-only field may still be written by a migration.
 */
data class ScenePropertyDescriptor(
    val name: String,
    val type: SceneValueType,
    val defaultValue: ScenePropertyValue? = null,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val enumValues: List<String> = emptyList(),
    val readable: Boolean = true,
    val writable: Boolean = true,
    val group: String = "General",
    val label: String = name,
    val unit: String = "",
    val description: String = "",
)

/** Editor-facing description of a component type. */
data class SceneComponentDescriptor(
    val id: String,
    val displayName: String,
    val editorGroup: String,
    val properties: List<ScenePropertyDescriptor>,
    val description: String = "",
) {
    fun property(name: String): ScenePropertyDescriptor? =
        properties.firstOrNull { it.name == name }
}

/** A flattened field an inspector can render for a given component. */
data class InspectorField(
    val componentId: String,
    val componentName: String,
    val descriptor: ScenePropertyDescriptor,
) {
    val name: String get() = descriptor.name
    val type: SceneValueType get() = descriptor.type
    val defaultValue: ScenePropertyValue? get() = descriptor.defaultValue
    val min: Double? get() = descriptor.min
    val max: Double? get() = descriptor.max
    val enumValues: List<String> get() = descriptor.enumValues
    val writable: Boolean get() = descriptor.writable
    val readable: Boolean get() = descriptor.readable
    val group: String get() = descriptor.group
    val label: String get() = descriptor.label
    val unit: String get() = descriptor.unit
}
