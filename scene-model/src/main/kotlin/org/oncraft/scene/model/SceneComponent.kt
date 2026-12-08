package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * A typed component bag on a [SceneEntity].
 *
 * The key in [SceneEntity.components] is the component id from the reflection
 * registry (`terrain`, `water`, ...). A component only stores properties that
 * explicitly differ from defaults; missing properties resolve through the
 * descriptor registry. This keeps documents small and lets new descriptor
 * defaults apply without rewriting every scene.
 */
data class SceneComponent @JsonCreator constructor(
    @JsonProperty("enabled") val enabled: Boolean = true,
    @JsonProperty("properties") val properties: Map<String, ScenePropertyValue> = emptyMap(),
) {
    fun property(name: String): ScenePropertyValue? = properties[name]
}
