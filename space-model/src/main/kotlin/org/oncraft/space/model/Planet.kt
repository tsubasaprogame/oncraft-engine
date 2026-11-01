package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef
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
    @JsonProperty("id") override val id: String,
    @JsonProperty("name") override val name: String = "",
    @JsonProperty("type") override val type: PlanetType = PlanetType.ROCKY,
    @JsonProperty("description") override val description: String = "",
    @JsonProperty("population") override val population: Long = 0,
    @JsonProperty("coordinates") val coordinates: Coordinates = Coordinates(0, 0),
    @JsonProperty("radius") override val radius: Int = 50,
    @JsonProperty("orbit") val orbit: Orbit? = null,
    @JsonProperty("facilities") override val facilities: List<Facility> = emptyList(),
    @JsonProperty("moons") val moons: List<Moon> = emptyList(),
    @JsonProperty("image") val image: AssetRef? = null
) : CelestialBody {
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

    /**
     * Float-версия positionAt.
     */
    fun positionAtFloat(tick: Long): Pair<Float, Float> =
        orbit?.positionAtFloat(tick)
            ?: Pair(coordinates.x.toFloat(), coordinates.y.toFloat())

    /**
     * Float-версия positionOfMoon. Без двойного усечения.
     */
    fun positionOfMoonFloat(moon: Moon, tick: Long): Pair<Float, Float> {
        val (px, py) = positionAtFloat(tick)
        val (rx, ry) = moon.positionRelativeToParentFloat(tick)
        return Pair(px + rx, py + ry)
    }

    fun findMoon(moonId: String): Moon? = moons.find { it.id == moonId }

    fun findFacility(facilityId: String): Facility? = facilities.find { it.id == facilityId }
}
