package org.oncraft.space.model.hit

/**
 * Result of a click hit-test against celestial bodies.
 * Null means empty space.
 */
sealed interface CelestialHit {
    data class Planet(val id: String) : CelestialHit
    data class Moon(val id: String, val parentPlanetId: String) : CelestialHit
    data class Station(val id: String) : CelestialHit
}

/**
 * Screen-space descriptor for a celestial body, built once per frame
 * by the renderer. All coordinates in screen pixels.
 */
data class CelestialScreenInfo(
    val hit: CelestialHit,
    val screenX: Float,
    val screenY: Float,
    val screenRadius: Float,
)

/**
 * Pure hit-test in screen space.
 *
 * Returns the topmost celestial body whose screen radius contains
 * the click point, or null if none. Smaller bodies take priority over
 * larger ones (drawn on top, more specific): moon over station over planet.
 *
 * @param clickX screen pixel X
 * @param clickY screen pixel Y
 * @param celestials list of visible celestial bodies with screen positions
 */
fun resolveCelestialHit(
    clickX: Float,
    clickY: Float,
    celestials: List<CelestialScreenInfo>,
): CelestialHit? {
    // Moon priority: iterate moons first (caller orders list or we filter)
    // Simpler: pick the smallest radius that contains the click.
    var best: CelestialHit? = null
    var bestRadius = Float.MAX_VALUE
    for (c in celestials) {
        val dx = clickX - c.screenX
        val dy = clickY - c.screenY
        val dist2 = dx * dx + dy * dy
        val r2 = c.screenRadius * c.screenRadius
        if (dist2 <= r2 && c.screenRadius < bestRadius) {
            best = c.hit
            bestRadius = c.screenRadius
        }
    }
    return best
}
