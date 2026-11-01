package org.oncraft.save.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode

/**
 * Один save-файл игры.
 *
 * sections — карта секций: "player" -> JsonNode, "quest" -> JsonNode, ...
 * JsonNode (не Any) — чтобы можно было сохранять секции, о которых
 * код ничего не знает. Это нужно для будущей совместимости.
 */
data class GameSave @JsonCreator constructor(
    @JsonProperty("formatVersion") val formatVersion: Int = 1,
    @JsonProperty("savedAt") val savedAt: String,
    @JsonProperty("playerName") val playerName: String = "",
    @JsonProperty("metadata") val metadata: SaveMetadata = SaveMetadata(),
    @JsonProperty("sections") val sections: Map<String, JsonNode> = emptyMap()
)
