package org.oncraft.steering

import kotlin.math.abs

/**
 * Immutable 2D vector used by the steering foundation.
 *
 * This is deliberately a local value type: the module depends on `:core` only and must not pull
 * in a render, physics or UI vector. Components must be finite; [x] and [y] are not silently
 * clamped, so invalid caller data fails fast with [IllegalArgumentException].
 *
 * Coordinates are world units. Velocities are world units per second, accelerations are world
 * units per second squared (see `docs/STEERING.md`).
 */
data class SteeringVec2(val x: Double, val y: Double) {
    init {
        require(x.isFinite() && y.isFinite()) { "SteeringVec2 components must be finite: ($x, $y)" }
    }

    /** Squared length. Can overflow for extreme finite components; use [length] for those. */
    val lengthSquared: Double
        get() = x * x + y * y

    /** Euclidean length, computed with a hypot implementation that avoids intermediate overflow. */
    fun length(): Double = StrictMath.hypot(x, y)

    /** Unit vector, or [ZERO] when the vector is shorter than [SteeringMath.EPSILON]. */
    fun normalizedOrZero(): SteeringVec2 {
        val len = length()
        return if (len <= SteeringMath.EPSILON) ZERO else SteeringVec2(x / len, y / len)
    }

    /**
     * Returns this vector scaled down to [maxLength] when it is longer, otherwise this vector.
     *
     * [maxLength] must be finite and non-negative. Zero maps to [ZERO].
     */
    fun limited(maxLength: Double): SteeringVec2 {
        require(maxLength.isFinite() && maxLength >= 0.0) {
            "maxLength must be finite and >= 0: $maxLength"
        }
        val len = length()
        if (len <= maxLength) return this
        if (len <= SteeringMath.EPSILON) return ZERO
        return scale(maxLength / len)
    }

    fun dot(other: SteeringVec2): Double = x * other.x + y * other.y

    /** 2D cross product / z component. Useful for heading-left tests. */
    fun cross(other: SteeringVec2): Double = x * other.y - y * other.x

    fun distanceTo(other: SteeringVec2): Double = (this - other).length()

    fun distanceSquaredTo(other: SteeringVec2): Double {
        val dx = x - other.x
        val dy = y - other.y
        return dx * dx + dy * dy
    }

    fun isZero(epsilon: Double = SteeringMath.EPSILON): Boolean {
        require(epsilon.isFinite() && epsilon >= 0.0) { "epsilon must be finite and >= 0: $epsilon" }
        return length() <= epsilon
    }

    operator fun plus(other: SteeringVec2): SteeringVec2 = SteeringVec2(x + other.x, y + other.y)

    operator fun minus(other: SteeringVec2): SteeringVec2 = SteeringVec2(x - other.x, y - other.y)

    operator fun times(factor: Double): SteeringVec2 = scale(factor)

    operator fun div(divisor: Double): SteeringVec2 {
        require(divisor.isFinite() && divisor != 0.0) { "divisor must be finite and non-zero: $divisor" }
        return SteeringVec2(x / divisor, y / divisor)
    }

    operator fun unaryMinus(): SteeringVec2 = SteeringVec2(-x, -y)

    fun scale(factor: Double): SteeringVec2 {
        require(factor.isFinite()) { "scale factor must be finite: $factor" }
        return SteeringVec2(x * factor, y * factor)
    }

    override fun toString(): String = "(${x.toShortString()}, ${y.toShortString()})"

    companion object {
        val ZERO: SteeringVec2 = SteeringVec2(0.0, 0.0)

        fun of(x: Double, y: Double): SteeringVec2 = SteeringVec2(x, y)

        /** Unit vector at [angleRadians] (counter-clockwise, `x` right, `y` up). */
        fun fromAngle(angleRadians: Double): SteeringVec2 {
            require(angleRadians.isFinite()) { "angle must be finite: $angleRadians" }
            return SteeringVec2(StrictMath.cos(angleRadians), StrictMath.sin(angleRadians))
        }
    }
}

internal fun Double.toShortString(): String {
    if (!isFinite()) return toString()
    if (this == 0.0) return "0"
    val rounded = kotlin.math.round(this * 1_000_000.0) / 1_000_000.0
    if (rounded == rounded.toLong().toDouble() && abs(rounded) < 1e15) {
        return rounded.toLong().toString()
    }
    return rounded.toString()
}
