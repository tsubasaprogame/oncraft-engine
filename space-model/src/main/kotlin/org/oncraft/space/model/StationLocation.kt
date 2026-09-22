package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

data class StationLocation(
    @JsonProperty("stationId") val stationId: String,
    @JsonProperty("coordinates") val coordinates: Coordinates,
    @JsonProperty("radius") val radius: Int = 30,
    @JsonProperty("orbit") val orbit: Orbit? = null
) {
    /** Позиция на данный tick. Если orbit == null — статичная coordinates. */
    fun positionAt(tick: Long): Coordinates = orbit?.positionAt(tick) ?: coordinates
}
