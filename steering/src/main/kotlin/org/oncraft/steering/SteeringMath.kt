package org.oncraft.steering

/**
 * Deterministic scalar helpers shared by every behavior.
 *
 * All angle helpers use radians and normalize into `[-PI, PI)`. Trigonometry goes through
 * [StrictMath] so results do not depend on the platform's `Math` intrinsics.
 */
object SteeringMath {
    /** Below this magnitude a vector is treated as zero for normalization and overlap handling. */
    const val EPSILON: Double = 1e-9

    const val TWO_PI: Double = StrictMath.PI * 2.0

    /** Clamps [value] into `[min, max]`; both bounds must be finite and ordered. */
    fun clamp(value: Double, min: Double, max: Double): Double {
        require(min.isFinite() && max.isFinite() && min <= max) {
            "invalid clamp range: [$min, $max]"
        }
        require(value.isFinite()) { "value must be finite: $value" }
        return value.coerceIn(min, max)
    }

    /** Clamps into `[0, 1]`; non-finite input collapses to `0` (used for caller data). */
    fun clampUnit(value: Double): Double {
        if (!value.isFinite()) return 0.0
        return value.coerceIn(0.0, 1.0)
    }

    /** Wraps an angle into `[-PI, PI)`. */
    fun normalizeAngle(angle: Double): Double {
        require(angle.isFinite()) { "angle must be finite: $angle" }
        var value = angle % TWO_PI
        if (value >= StrictMath.PI) value -= TWO_PI
        if (value < -StrictMath.PI) value += TWO_PI
        return value
    }

    /** Heading of [vector]; zero vectors report `0`. */
    fun angleOf(vector: SteeringVec2): Double =
        if (vector.isZero()) 0.0 else StrictMath.atan2(vector.y, vector.x)

    /** Rotates [vector] by +90 degrees (counter-clockwise). */
    fun perpendicularLeft(vector: SteeringVec2): SteeringVec2 = SteeringVec2(-vector.y, vector.x)

    /** Rotates [vector] by -90 degrees (clockwise). */
    fun perpendicularRight(vector: SteeringVec2): SteeringVec2 = SteeringVec2(vector.y, -vector.x)

    /**
     * Deterministic signed value in `[-1, 1)` derived from [seed] and [step].
     *
     * This is a SplitMix64-style integer mix, not a random-number generator: no clock, no
     * shared state and no platform RNG. Callers advance [step] themselves.
     */
    fun signedUnit(seed: Long, step: Long): Double {
        val mixed = mix64(seed + GOLDEN_GAMMA * (step + 1L))
        val mantissa = (mixed ushr 11).toDouble() * (1.0 / (1L shl 53).toDouble())
        return mantissa * 2.0 - 1.0
    }

    /**
     * Deterministic unit direction for two exactly overlapping agents.
     *
     * Uses the symmetric pair of ids so both agents (or either iteration order) pick the same
     * separating axis. The angle is derived from the mixed id pair, never from iteration order.
     */
    fun overlapDirection(idA: Long, idB: Long): SteeringVec2 {
        val lo = if (idA <= idB) idA else idB
        val hi = if (idA <= idB) idB else idA
        val mixed = mix64(lo xor (hi * GOLDEN_GAMMA))
        val angle = signedUnit(mixed, 0L) * StrictMath.PI
        return SteeringVec2.fromAngle(angle)
    }

    /** Saturating add for diagnostic tick counters. */
    fun addTicks(current: Long, deltaTicks: Int): Long {
        require(deltaTicks >= 0) { "deltaTicks must be >= 0: $deltaTicks" }
        if (deltaTicks == 0) return current
        val sum = current + deltaTicks.toLong()
        return if (sum < current) Long.MAX_VALUE else sum
    }

    internal fun mix64(input: Long): Long {
        var z = input
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    internal const val GOLDEN_GAMMA: Long = -7046029254386353131L

    internal fun finiteNonNegative(value: Double, name: String): Double {
        require(value.isFinite() && value >= 0.0) { "$name must be finite and >= 0: $value" }
        return value
    }

    internal fun finitePositive(value: Double, name: String): Double {
        require(value.isFinite() && value > 0.0) { "$name must be finite and > 0: $value" }
        return value
    }

    internal fun nonNegativeInt(value: Int, name: String): Int {
        require(value >= 0) { "$name must be >= 0: $value" }
        return value
    }
}
