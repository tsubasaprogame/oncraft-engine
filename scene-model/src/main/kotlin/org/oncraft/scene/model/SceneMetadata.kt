package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/** Document-level metadata that is not part of the entity graph. */
data class SceneMetadata @JsonCreator constructor(
    @JsonProperty("description") val description: String = "",
    @JsonProperty("author") val author: String = "",
    @JsonProperty("tags") val tags: List<String> = emptyList(),
    @JsonProperty("custom") val custom: Map<String, String> = emptyMap(),
    /** Optional entity id used by play-in-editor as the player spawn point. */
    @JsonProperty("playerStartEntityId") val playerStartEntityId: String? = null,
)
