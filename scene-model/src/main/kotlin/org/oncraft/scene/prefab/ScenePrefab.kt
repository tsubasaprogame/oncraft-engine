package org.oncraft.scene.prefab

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValueType

/**
 * Deterministic authoring prefab (v1).
 *
 * A prefab is a **template**, not a save section and not runtime state. It
 * stores a flat list of local entities, typed parameters and bindings from
 * parameters to entity properties. Instantiation ([PrefabInstantiator]) turns
 * it into ordinary scene entities with globally unique ids.
 *
 * The prefab has one **root entity**. Every other local entity must be a
 * descendant of that root. Nested prefab references are represented by
 * [nestedPrefabs] so that the format is forward-describable, but v1 rejects
 * them explicitly (`NESTED_PREFABS_UNSUPPORTED`). See `docs/PREFAB_FORMAT.md`.
 */
data class ScenePrefab @JsonCreator constructor(
    /** Format version of this prefab; see [ScenePrefabFormat]. */
    @JsonProperty("version") val version: Int = ScenePrefabFormat.CURRENT_VERSION,
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String = "",
    @JsonProperty("description") val description: String = "",
    @JsonProperty("metadata") val metadata: Map<String, String> = emptyMap(),
    /** Optional authoring tags/layers advertised by the prefab as a whole. */
    @JsonProperty("tags") val tags: List<String> = emptyList(),
    @JsonProperty("layers") val layers: List<String> = emptyList(),
    /** Local id of the single root entity. Required for a non-empty prefab. */
    @JsonProperty("rootEntityId") val rootEntityId: String? = null,
    @JsonProperty("parameters") val parameters: List<ScenePrefabParameter> = emptyList(),
    @JsonProperty("bindings") val bindings: List<ScenePrefabBinding> = emptyList(),
    @JsonProperty("entities") val entities: List<ScenePrefabEntity> = emptyList(),
    /** Reserved for a future nested-prefab format; non-empty values are rejected. */
    @JsonProperty("nestedPrefabs") val nestedPrefabs: List<SceneNestedPrefab> = emptyList(),
) {
    fun entity(id: String): ScenePrefabEntity? = entities.firstOrNull { it.id == id }

    fun parameter(name: String): ScenePrefabParameter? = parameters.firstOrNull { it.name == name }

    fun bindingsFor(parameterName: String): List<ScenePrefabBinding> =
        bindings.filter { it.parameter == parameterName }

    @get:JsonIgnore
    val root: ScenePrefabEntity?
        get() = rootEntityId?.let(::entity)

    /**
     * Canonical form used for serialization and equality of authoring data:
     * metadata keys, parameters (by name), bindings (by target) and entities
     * (by `(parentId, order, id)`) are ordered deterministically. Repeated
     * calls are a no-op.
     */
    fun canonical(): ScenePrefab = copy(
        metadata = metadata.toSortedMap(),
        parameters = parameters.map { it.canonical() }.sortedBy { it.name },
        bindings = bindings.sortedWith(BINDING_ORDER),
        entities = entities.map { it.canonical() }.sortedWith(ENTITY_ORDER),
        nestedPrefabs = nestedPrefabs.sortedWith(NESTED_ORDER),
    )

    companion object {
        val SIBLING_ORDER: Comparator<ScenePrefabEntity> =
            compareBy<ScenePrefabEntity>({ it.order }, { it.id })

        /** Groups siblings under their local parent id; serialization order only. */
        val ENTITY_ORDER: Comparator<ScenePrefabEntity> =
            compareBy<ScenePrefabEntity>({ it.parentId ?: "" }, { it.order }, { it.id })

        val BINDING_ORDER: Comparator<ScenePrefabBinding> = compareBy(
            { it.parameter },
            { it.entityId },
            { it.componentId },
            { it.propertyName },
        )

        val NESTED_ORDER: Comparator<SceneNestedPrefab> = compareBy(
            { it.prefabId },
            { it.instanceId },
            { it.parentEntityId ?: "" },
        )
    }
}

/**
 * One local entity inside a prefab.
 *
 * The shape mirrors [org.oncraft.scene.model.SceneEntity] but [id] is a
 * **local** id, scoped to the prefab. It is remapped to a globally unique id
 * during instantiation.
 */
data class ScenePrefabEntity @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String = id,
    @JsonProperty("parentId") val parentId: String? = null,
    @JsonProperty("order") val order: Int = 0,
    @JsonProperty("active") val active: Boolean = true,
    @JsonProperty("layer") val layer: String = "default",
    @JsonProperty("tags") val tags: List<String> = emptyList(),
    @JsonProperty("transform") val transform: SceneTransform = SceneTransform.IDENTITY,
    @JsonProperty("components") val components: Map<String, SceneComponent> = emptyMap(),
    @JsonProperty("assets") val assets: Map<String, AssetRef> = emptyMap(),
    @JsonProperty("metadata") val metadata: Map<String, String> = emptyMap(),
) {
    fun component(id: String): SceneComponent? = components[id]

    fun property(componentId: String, propertyName: String): ScenePropertyValue? =
        components[componentId]?.properties?.get(propertyName)

    fun canonical(): ScenePrefabEntity = copy(
        components = components.toSortedMap().mapValues { (_, component) ->
            component.copy(properties = component.properties.toSortedMap())
        },
        assets = assets.toSortedMap(),
        metadata = metadata.toSortedMap(),
    )
}

/**
 * A typed prefab parameter with a default, an optional numeric range and
 * optional enum values.
 *
 * [type] and [defaultValue] use the same tagged value model as scene
 * components, so a parameter can be applied to a component property or to a
 * transform channel without a second type system.
 */
data class ScenePrefabParameter @JsonCreator constructor(
    @JsonProperty("name") val name: String,
    @JsonProperty("label") val label: String = "",
    @JsonProperty("type") val type: SceneValueType = SceneValueType.FLOAT,
    @JsonProperty("default") val defaultValue: ScenePropertyValue = ScenePropertyValue.float(0.0),
    @JsonProperty("min") val min: Double? = null,
    @JsonProperty("max") val max: Double? = null,
    @JsonProperty("step") val step: Double? = null,
    @JsonProperty("enumValues") val enumValues: List<String> = emptyList(),
    @JsonProperty("group") val group: String = "General",
    @JsonProperty("description") val description: String = "",
) {
    fun canonical(): ScenePrefabParameter = copy(enumValues = enumValues.distinct())

    /** Human-readable value used by the inspector and parameter lists. */
    fun format(value: ScenePropertyValue): String? = when (value.type) {
        SceneValueType.FLOAT -> value.number?.toString()
        SceneValueType.INT -> value.integer?.toString()
        SceneValueType.BOOL -> value.boolean?.toString()
        SceneValueType.STRING, SceneValueType.ENUM -> value.text
        SceneValueType.VECTOR3 -> value.vector?.let { "(${it.x}, ${it.y}, ${it.z})" }
        SceneValueType.ASSET -> value.assetRef?.let { it.custom ?: it.standard }
    }
}

/**
 * Binds a parameter to a property of one local prefab entity.
 *
 * `componentId == "transform"` targets `position`, `rotation` or `scale`;
 * every other component id targets a stored/known property. Bindings are
 * applied before explicit per-instance overrides.
 */
data class ScenePrefabBinding @JsonCreator constructor(
    @JsonProperty("parameter") val parameter: String,
    @JsonProperty("entityId") val entityId: String,
    @JsonProperty("componentId") val componentId: String = TRANSFORM_COMPONENT,
    @JsonProperty("property") val propertyName: String,
) {
    @get:JsonIgnore
    val isTransform: Boolean get() = componentId == TRANSFORM_COMPONENT

    companion object {
        const val TRANSFORM_COMPONENT: String = "transform"
        val TRANSFORM_CHANNELS: Set<String> = setOf("position", "rotation", "scale")
    }
}

/**
 * Placeholder for nested prefabs. v1 rejects every entry; the field exists so
 * a future version can grow without changing the meaning of existing fields.
 */
data class SceneNestedPrefab @JsonCreator constructor(
    @JsonProperty("prefabId") val prefabId: String,
    @JsonProperty("instanceId") val instanceId: String = "",
    @JsonProperty("parentEntityId") val parentEntityId: String? = null,
)
