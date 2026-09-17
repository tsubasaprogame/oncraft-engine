package org.oncraft.grid.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

data class PlanetLocation(
    @JsonProperty("planetId") val planetId: String,
    @JsonProperty("coordinates") val coordinates: Coordinates,
    @JsonProperty("radius") val radius: Int = 50
)
