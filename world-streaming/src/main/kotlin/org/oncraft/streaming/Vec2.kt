package org.oncraft.streaming

import kotlin.math.sqrt

/**
 * Immutable 2D vector on the horizontal world plane, in meters.
 *
 * `x` is world X and `y` is world Z. Components are [Double] because the engine world uses a
 * 16 km floating origin and positions must not be rounded before cell conversion. The constructor
 * rejects non-finite components, so an invalid camera or velocity fails at the API boundary.
 */
data class Vec2(val x: Double, val y: Double) {
    init {
        require(x.isFinite() && y.isFinite()) {
            "Vec2 components must be finite: ($x, $y)"
        }
    }

    operator fun plus(other: Vec2): Vec2 = Vec2(x + other.x, y + other.y)

    operator fun minus(other: Vec2): Vec2 = Vec2(x - other.x, y - other.y)

    operator fun times(scale: Double): Vec2 = Vec2(x * scale, y * scale)

    fun length(): Double = sqrt(x * x + y * y)

    companion object {
        val ZERO = Vec2(0.0, 0.0)
    }
}
