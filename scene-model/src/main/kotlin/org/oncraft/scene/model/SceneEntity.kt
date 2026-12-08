package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef

/**
 * One node of the authoring scene graph.
 *
 * The document stores entities as a **flat list** with an optional
 * [parentId]. This keeps JSON stable and cheap to diff, avoids deep nesting
 * limits and lets an inspector index by id in one pass. The editor derives the
 * tree view with [SceneDocument.childrenOf]; the runtime is free to keep its
 * own representation.
 *
 * [order] is the authored sibling order. It is not an array index: reordering
 * entities in the file does not change the scene as long as order values are
 * preserved.
 */
data class SceneEntity @JsonCreator constructor(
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
}
