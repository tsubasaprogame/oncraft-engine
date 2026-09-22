package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Moon — natural satellite of a planet.
 *
 * Combines grid physics (coordinates, radius, orbit) and galaxy semantics
 * (name, description, population, facilities).
 *
 * Merged from grid-model.MoonLocation and galaxy-model.Planet(type=MOON).
 */
data class Moon @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String = "",
    @JsonProperty("description") val description: String = "",
    @JsonProperty("population") val population: Long = 0,
    @JsonProperty("radius") val radius: Int = 10,
    @JsonProperty("orbit") val orbit: Orbit? = null,
    @JsonProperty("facilities") val facilities: List<Facility> = emptyList()
) {
    init {
        require(id.isNotBlank()) { "moon id must not be blank" }
        require(radius > 0) { "radius must be > 0" }
    }

    /**
     * Position of this moon for a given tick.
     * If orbit == null, uses parent planet center (position determined by parent).
     * Parent is applied by Planet.positionOfMoon(moon, tick).
     */
    fun positionRelativeToParent(tick: Long): Coordinates =
        orbit?.positionAt(tick) ?: Coordinates(0, 0)
}
