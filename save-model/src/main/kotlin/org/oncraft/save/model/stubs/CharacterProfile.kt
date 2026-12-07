package org.oncraft.save.model.stubs

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Профиль персонажа. Заглушка — характер, мораль, титулы.
 */
data class CharacterProfile @JsonCreator constructor(
    @JsonProperty("traits") val traits: List<String> = emptyList(),
    @JsonProperty("background") val background: String = "",
    @JsonProperty("morality") val morality: Int = 0,
    @JsonProperty("title") val title: String = ""
)
