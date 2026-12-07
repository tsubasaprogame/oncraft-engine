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
    @JsonProperty("image") val image: AssetRef? = null,
    /**
     * Визуальный профиль тела для рендера. Не задан — берётся из [type]
     * (например `desert`). Позволяет различать планеты одного типа:
     * Юпитер и Сатурн оба `GAS_GIANT`, но рисуются разными профилями.
     * На игровые правила не влияет.
     */
    @JsonProperty("modelId") val modelId: String? = null
) : CelestialBody {
    init {
        require(id.isNotBlank()) { "planet id must not be blank" }
        require(radius > 0) { "radius must be > 0" }
    }

    /**
     * Position of the planet itself at given tick.
     *
     * У барицентрической пары планета качается вокруг общего центра масс:
     * центр её гелиоцентрической орбиты — это барицентр, а сама планета
     * смещена от него в сторону, противоположную крупной луне.
     */
    fun positionAt(tick: Long): Coordinates {
        val base = orbit?.positionAt(tick) ?: coordinates
        if (!hasBarycentricMoon()) return base
        val (wx, wy) = barycenterOffsetAtFloat(tick)
        return Coordinates((base.x + wx).toInt(), (base.y + wy).toInt())
    }

    /** Absolute position of a moon around this planet at given tick. */
    fun positionOfMoon(moon: Moon, tick: Long): Coordinates {
        val parent = positionAt(tick)
        val rel = moon.positionRelativeToParent(tick)
        return Coordinates(parent.x + rel.x, parent.y + rel.y)
    }

    /**
     * Float-версия positionAt.
     */
    fun positionAtFloat(tick: Long): Pair<Float, Float> {
        val (bx, by) = orbit?.positionAtFloat(tick)
            ?: Pair(coordinates.x.toFloat(), coordinates.y.toFloat())
        if (!hasBarycentricMoon()) return Pair(bx, by)
        val (wx, wy) = barycenterOffsetAtFloat(tick)
        return Pair(bx + wx, by + wy)
    }

    /**
     * Float-версия positionOfMoon. Без двойного усечения.
     */
    fun positionOfMoonFloat(moon: Moon, tick: Long): Pair<Float, Float> {
        val (px, py) = positionAtFloat(tick)
        val (rx, ry) = moon.positionRelativeToParentFloat(tick)
        return Pair(px + rx, py + ry)
    }

    private fun hasBarycentricMoon(): Boolean = moons.any { it.barycenterFraction > 0.0 }

    /**
     * Смещение планеты от барицентра: минус доля разделения каждой
     * барицентрической луны вдоль её текущего направления.
     */
    private fun barycenterOffsetAtFloat(tick: Long): Pair<Float, Float> {
        var dx = 0.0
        var dy = 0.0
        for (moon in moons) {
            val fraction = moon.barycenterFraction
            if (fraction <= 0.0) continue
            val moonOrbit = moon.orbit ?: continue
            val (ux, uy) = moonOrbit.directionAtFloat(tick)
            val shift = fraction * moonOrbit.radius
            dx -= shift * ux
            dy -= shift * uy
        }
        return Pair(dx.toFloat(), dy.toFloat())
    }

    fun findMoon(moonId: String): Moon? = moons.find { it.id == moonId }

    fun findFacility(facilityId: String): Facility? = facilities.find { it.id == facilityId }
}
