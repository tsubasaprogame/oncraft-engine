package org.oncraft.grid.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

data class StationLocation(
    @JsonProperty("stationId") val stationId: String,
    @JsonProperty("coordinates") val coordinates: Coordinates,
    @JsonProperty("radius") val radius: Int = 30
)
