package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ShipTemplate @JsonCreator constructor(
    @JsonProperty("id") override val id: String,
    @JsonProperty("name") override val name: String,
    @JsonProperty("description") override val description: String = "",
    @JsonProperty("hullHp") val hullHp: Int = 100,
    @JsonProperty("shieldHp") val shieldHp: Int = 50,
    @JsonProperty("maxFuel") val maxFuel: Int = 20,
    @JsonProperty("cargoCapacity") val cargoCapacity: Int = 10,
    @JsonProperty("speed") val speed: Int = 5,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap()
) : Template
