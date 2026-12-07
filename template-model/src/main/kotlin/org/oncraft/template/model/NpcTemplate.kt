package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class NpcTemplate @JsonCreator constructor(
    @JsonProperty("id") override val id: String,
    @JsonProperty("name") override val name: String,
    @JsonProperty("description") override val description: String = "",
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("hp") val hp: Int = 50,
    @JsonProperty("attackPower") val attackPower: Int = 3,
    @JsonProperty("attackRange") val attackRange: Int = 1,
    @JsonProperty("speed") val speed: Int = 4,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap()
) : Template
