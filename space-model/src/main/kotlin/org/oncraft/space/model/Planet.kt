package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Planet — celestial body in a star system.
 *
 * Combines grid physics (coordinates, radius, orbit, moons)
 * and galaxy semantics (name, type, description, population, facilities).
 *
 * Merged from grid-model.PlanetLocation and galaxy-model.Planet.
 */
data class Planet @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String = "",
    @JsonProperty("type") val type: PlanetType = PlanetType.ROCKY,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("population") val population: Long = 0,
    @JsonProperty("coordinates") val coordinates: Coordinates = Coordinates(0, 0),
    @JsonProperty("radius") val radius: Int = 50,
    @JsonProperty("orbit") val orbit: Orbit? = null,
    @JsonProperty("facilities") val facilities: List<Facility> = emptyList(),
    @JsonProperty("moons") val moons: List<Moon> = emptyList()
) {
    init {
        require(id.isNotBlank()) { "planet id must not be blank" }
        require(radius > 0) { "radius must be > 0" }
    }

    /** Position of the planet itself at given tick. */
    fun positionAt(tick: Long): Coordinates =
        orbit?.positionAt(tick) ?: coordinates

    /** Absolute position of a moon around this planet at given tick. */
    fun positionOfMoon(moon: Moon, tick: Long): Coordinates {
        val parent = positionAt(tick)
        val rel = moon.positionRelativeToParent(tick)
        return Coordinates(parent.x + rel.x, parent.y + rel.y)
    }

    fun findMoon(moonId: String): Moon? = moons.find { it.id == moonId }

    fun findFacility(facilityId: String): Facility? = facilities.find { it.id == facilityId }
}
