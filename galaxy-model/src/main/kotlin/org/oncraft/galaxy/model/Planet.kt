package org.oncraft.galaxy.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class Planet @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("type") val type: PlanetType,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("population") val population: Long = 0,
    @JsonProperty("facilities") val facilities: List<Facility> = emptyList(),
    @JsonProperty("moons") val moons: List<Planet> = emptyList()
)
