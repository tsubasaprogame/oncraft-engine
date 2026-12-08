package org.oncraft.scene.reflection

import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue

/**
 * Small facade the editor inspector can query without knowing descriptor
 * internals.
 *
 * The inspector never mutates a document: it reads stored values and falls back
 * to descriptor defaults. Writing values is a separate command/undo concern.
 */
class SceneInspector(
    private val registry: SceneReflectionRegistry = SceneReflectionRegistry.builtIns(),
) {
    fun components(): List<SceneComponentDescriptor> = registry.components()

    fun component(componentId: String): SceneComponentDescriptor? = registry.component(componentId)

    fun fields(componentId: String): List<InspectorField> = registry.inspectorFields(componentId)

    fun writableFields(componentId: String): List<InspectorField> =
        fields(componentId).filter { it.writable }

    fun groups(componentId: String): List<String> = registry.groups(componentId)

    fun defaults(componentId: String): Map<String, ScenePropertyValue> =
        registry.defaults(componentId)

    fun field(componentId: String, propertyName: String): InspectorField? =
        registry.property(componentId, propertyName)?.let { descriptor ->
            val component = registry.component(componentId) ?: return null
            InspectorField(component.id, component.displayName, descriptor)
        }

    /**
     * Current value for an inspector field: the stored value when the entity
     * overrides it, otherwise the descriptor default.
     */
    fun currentValue(
        entity: SceneEntity,
        componentId: String,
        propertyName: String,
    ): ScenePropertyValue? {
        if (componentId == BuiltInSceneDescriptors.TRANSFORM) {
            transformValue(entity, propertyName)?.let { return it }
        }
        return entity.property(componentId, propertyName)
            ?: registry.defaultValue(componentId, propertyName)
    }

    fun currentValue(
        document: SceneDocument,
        entityId: String,
        componentId: String,
        propertyName: String,
    ): ScenePropertyValue? = document.entity(entityId)
        ?.let { currentValue(it, componentId, propertyName) }

    private fun transformValue(entity: SceneEntity, propertyName: String): ScenePropertyValue? =
        when (propertyName) {
            "position" -> ScenePropertyValue.vector(entity.transform.position)
            "rotation" -> ScenePropertyValue.vector(entity.transform.rotation)
            "scale" -> ScenePropertyValue.vector(entity.transform.scale)
            else -> null
        }
}
