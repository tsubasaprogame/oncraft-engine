package org.oncraft.galaxy.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class StarSystem @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("coordinates") val coordinates: Coordinates,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("questFile") val questFile: String? = null,
    @JsonProperty("starClass") val starClass: String = "G",
    @JsonProperty("planets") val planets: List<Planet> = emptyList()
)
