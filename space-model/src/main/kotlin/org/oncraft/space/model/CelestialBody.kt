package org.oncraft.space.model

/**
 * Common interface for landable celestial bodies: Planet and Moon.
 *
 * Used by GalaxyEngine when looking up "current landable target".
 * Both Planet and Moon have these fields, and consumers can use them
 * without knowing whether they're dealing with a planet or a moon.
 *
 * For type-specific behavior (e.g. Planet.type, Planet.moons, Moon has no moons),
 * use `is Planet` / `is Moon` checks.
 */
interface CelestialBody {
    val id: String
    val name: String
    val type: PlanetType
    val description: String
    val population: Long
    val radius: Int
    val facilities: List<Facility>
}
