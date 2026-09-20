package org.oncraft.grid.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Луна планеты. Орбита — локальная (вокруг 0,0).
 * positionAt(parentPos, tick) → мировые координаты.
 * parentPlanetId — задел для будущего плоского списка в SystemMap.
 */
data class MoonLocation(
    @JsonProperty("moonId") val moonId: String,
    @JsonProperty("parentPlanetId") val parentPlanetId: String,
    @JsonProperty("radius") val radius: Int = 15,
    @JsonProperty("orbit") val orbit: Orbit
) {
    init {
        require(moonId.isNotBlank()) { "moonId must not be blank" }
        require(parentPlanetId.isNotBlank()) { "parentPlanetId must not be blank" }
        require(radius > 0) { "radius must be > 0" }
    }

    fun positionAt(parentPos: Coordinates, tick: Long): Coordinates {
        val off = orbit.offsetAt(tick)
        return Coordinates(parentPos.x + off.x, parentPos.y + off.y)
    }
}
