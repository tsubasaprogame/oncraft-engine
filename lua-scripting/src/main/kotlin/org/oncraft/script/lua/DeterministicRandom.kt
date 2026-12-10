package org.oncraft.script.lua

/**
 * SplitMix64 stream used for `math.random`.
 *
 * The stream is created per invocation from `(configured seed, host.tick())`, so replaying the
 * same script at the same tick with the same seed produces the same numbers regardless of how many
 * times the runtime was used before. No global RNG, wall clock or `kotlin.random` is involved.
 */
internal class DeterministicRandom(seed: Long) {
    private var state: Long = seed

    fun reset(seed: Long) {
        state = seed
    }

    fun nextLong(): Long {
        state += GOLDEN_GAMMA
        var z = state
        z = (z xor (z ushr 30)) * MIX_1
        z = (z xor (z ushr 27)) * MIX_2
        return z xor (z ushr 31)
    }

    /** Uniform double in `[0.0, 1.0)` using 53 random mantissa bits. */
    fun nextDouble(): Double {
        val bits = nextLong() ushr 11
        return bits.toDouble() / TWO_POW_53
    }

    /** Uniform integer in `[0, bound)`; [bound] must be positive. */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        return (nextDouble() * bound).toInt().coerceIn(0, bound - 1)
    }

    companion object {
        private const val GOLDEN_GAMMA: Long = -7046029254386353131L // 0x9E3779B97F4A7C15
        private const val MIX_1: Long = -4658895280553007687L // 0xBF58476D1CE4E5B9
        private const val MIX_2: Long = -7723592293110705685L // 0x94D049BB133111EB
        private const val TWO_POW_53: Double = 9007199254740992.0

        /** Deterministically mixes the host seed with the current tick. */
        fun seedFor(seed: Long, tick: Long): Long {
            var z = seed xor (tick * GOLDEN_GAMMA)
            z = (z xor (z ushr 30)) * MIX_1
            z = (z xor (z ushr 27)) * MIX_2
            return z xor (z ushr 31)
        }
    }
}
