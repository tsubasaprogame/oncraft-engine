package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef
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
    @JsonProperty("id") override val id: String,
    @JsonProperty("name") override val name: String = "",
    @JsonProperty("type") override val type: PlanetType = PlanetType.MOON,
    @JsonProperty("description") override val description: String = "",
    @JsonProperty("population") override val population: Long = 0,
    @JsonProperty("radius") override val radius: Int = 10,
    @JsonProperty("orbit") val orbit: Orbit? = null,
    /**
     * Доля разделения, на которую родитель смещён от общего барицентра.
     *
     * `0` — обычная луна: центр орбиты совпадает с центром планеты.
     * Для барицентрической пары (Плутон-Харон) `orbit.radius` — разделение
     * между центрами тел, а планета качается вокруг барицентра на
     * `barycenterFraction * orbit.radius`. Доля меньше 0.5, иначе барицентр
     * оказался бы ближе к луне, чем к планете.
     */
    @JsonProperty("barycenterFraction") val barycenterFraction: Double = 0.0,
    @JsonProperty("facilities") override val facilities: List<Facility> = emptyList(),
    @JsonProperty("image") val image: AssetRef? = null
) : CelestialBody {
    init {
        require(id.isNotBlank()) { "moon id must not be blank" }
        require(radius > 0) { "radius must be > 0" }
        require(barycenterFraction >= 0.0 && barycenterFraction < 0.5) {
            "moon '$id' barycenterFraction must be in [0, 0.5)"
        }
        require(barycenterFraction == 0.0 || orbit != null) {
            "moon '$id' needs an orbit for a barycentric pair"
        }
    }

    /**
     * Position of this moon for a given tick.
     * If orbit == null, uses parent planet center (position determined by parent).
     * Parent is applied by Planet.positionOfMoon(moon, tick).
     *
     * Для барицентрической пары это смещение уже равно разделению тел:
     * планета сдвинута в противоположную сторону, поэтому сумма
     * `Planet.positionAt + positionRelativeToParent` остаётся верной.
     */
    fun positionRelativeToParent(tick: Long): Coordinates =
        orbit?.offsetAt(tick) ?: Coordinates(0, 0)

    fun positionRelativeToParentFloat(tick: Long): Pair<Float, Float> =
        orbit?.positionAtFloat(tick)
            ?: Pair(0f, 0f)
}
