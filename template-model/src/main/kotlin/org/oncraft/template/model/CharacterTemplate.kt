package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class CharacterTemplate @JsonCreator constructor(
    @JsonProperty("id") override val id: String,
    @JsonProperty("name") override val name: String,
    @JsonProperty("description") override val description: String = "",
    @JsonProperty("hp") val hp: Int = 100,
    @JsonProperty("attackPower") val attackPower: Int = 5,
    @JsonProperty("attackRange") val attackRange: Int = 1,
    @JsonProperty("speed") val speed: Int = 5,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap()
) : Template
