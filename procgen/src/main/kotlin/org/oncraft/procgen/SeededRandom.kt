package org.oncraft.procgen

/**
 * Mutable SplitMix64 pseudo-random generator with an explicit 64-bit seed.
 *
 * The algorithm is deliberately small and fully specified here so that the sequence is stable
 * across JVMs, platforms and runs. It is the canonical SplitMix64 construction:
 *
 * ```
 * state += 0x9E3779B97F4A7C15
 * z = state
 * z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9
 * z = (z xor (z ushr 27)) * 0x94D049BB133111EB
 * result = z xor (z ushr 31)
 * ```
 *
 * Test vector for `SeededRandom(0L).nextLong()`:
 *
 * ```
 * 0xE220A8397B1DCDAF, 0x6E789E6AA1B965F4, 0x06C45D188009454F, 0xF88BB8A8724C81EC
 * ```
 *
 * The generator never reads a clock, never uses a platform RNG and never consults thread-local or
 * global state. Instances are mutable and **not thread-safe**: create one instance per generation
 * stream and do not share it between threads.
 */
class SeededRandom(seed: Long) {

    /** The seed supplied to the constructor. Forking is always relative to this value. */
    val seed: Long = seed

    private var state: Long = seed

    /**
     * Returns the next 64-bit value. The full `Long` range is used, including negative values.
     * Consumes exactly one SplitMix64 step.
     */
    fun nextLong(): Long {
        state += GOLDEN_GAMMA
        return mix64(state)
    }

    /**
     * Returns a uniformly distributed value in `0 until bound` (upper bound exclusive).
     * Consumes one or more [nextLong] values.
     *
     * @throws IllegalArgumentException if [bound] is zero or negative.
     */
    fun nextLong(bound: Long): Long {
        require(bound > 0L) { "bound must be positive, got $bound" }
        val mask = bound - 1L
        if (bound and mask == 0L) {
            // Power of two: masking is unbiased and consumes one value.
            return nextLong() and mask
        }
        // Rejection sampling avoids the modulo bias of a plain `% bound`. The signed overflow in
        // this expression is intentional: it is the classic Java-compatible check for whether the
        // candidate is in the largest complete block below 2^63.
        while (true) {
            val candidate = nextLong() ushr 1
            val remainder = candidate % bound
            if (candidate + mask - remainder >= 0L) return remainder
        }
    }

    /**
     * Returns a uniformly distributed value in `0 until bound` (upper bound exclusive).
     *
     * @throws IllegalArgumentException if [bound] is zero or negative.
     */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive, got $bound" }
        return nextLong(bound.toLong()).toInt()
    }

    /**
     * Returns a uniformly distributed value in `fromInclusive until untilExclusive`.
     *
     * @throws IllegalArgumentException if the range is empty.
     */
    fun nextInt(fromInclusive: Int, untilExclusive: Int): Int {
        require(untilExclusive > fromInclusive) {
            "untilExclusive must be greater than fromInclusive, got " +
                "$fromInclusive until $untilExclusive"
        }
        val range = untilExclusive.toLong() - fromInclusive.toLong()
        return (fromInclusive.toLong() + nextLong(range)).toInt()
    }

    /** Returns a uniformly distributed 32-bit value with the full `Int` range. */
    fun nextInt(): Int = nextLong().toInt()

    /** Returns a uniformly distributed value in `[0.0, 1.0)` with 53 bits of precision. */
    fun nextDouble(): Double = (nextLong() ushr 11).toDouble() / TWO_POW_53

    /** Returns a uniformly distributed value in `[0.0f, 1.0f)` with 24 bits of precision. */
    fun nextFloat(): Float = (nextLong() ushr 40).toFloat() / TWO_POW_24

    /** Returns a uniformly distributed boolean. */
    fun nextBoolean(): Boolean = (nextLong() and 1L) != 0L

    /**
     * Derives an independent deterministic stream from the **constructor seed** and [stream].
     *
     * The parent's current position is not advanced, so the same `(seed, stream)` pair always
     * produces the same child, regardless of how many values the parent has already drawn.
     * Different stream identifiers produce different child seeds.
     */
    fun fork(stream: Long): SeededRandom = SeededRandom(mix64(seed + GOLDEN_GAMMA * stream))

    /**
     * Derives an independent deterministic stream from a stable string name.
     *
     * Equivalent to `fork(seedOf(name))`; see [seedOf] for the hash contract.
     */
    fun stream(name: String): SeededRandom = fork(seedOf(name))

    companion object {
        /** SplitMix64 increment, the signed representation of `0x9E3779B97F4A7C15`. */
        const val GOLDEN_GAMMA: Long = -7046029254386353131L

        // Signed representations of 0xBF58476D1CE4E5B9 and 0x94D049BB133111EB.
        private const val MIX_MULTIPLIER_1: Long = -4658895280553007687L
        private const val MIX_MULTIPLIER_2: Long = -7723592293110705685L

        // FNV-1a 64-bit offset basis and prime.
        private const val FNV_OFFSET_BASIS: Long = -3750763034362895579L
        private const val FNV_PRIME: Long = 1099511628211L

        private const val TWO_POW_53: Double = 9007199254740992.0
        private const val TWO_POW_24: Float = 16777216.0f

        /**
         * The SplitMix64 finalizer. It is a bijection on 64-bit values and exposes no state, so it
         * is safe to use for seed mixing and for deriving child seeds.
         */
        fun mix64(value: Long): Long {
            var z = value
            z = (z xor (z ushr 30)) * MIX_MULTIPLIER_1
            z = (z xor (z ushr 27)) * MIX_MULTIPLIER_2
            return z xor (z ushr 31)
        }

        /**
         * Stable 64-bit hash of a UTF-8 string: FNV-1a followed by [mix64].
         *
         * The encoding is explicitly UTF-8 so the result does not depend on the platform default
         * charset. The empty string is valid. These values are part of the determinism contract:
         * changing the hash or the finalizer requires a procgen format/version bump.
         */
        fun seedOf(name: String): Long {
            var hash = FNV_OFFSET_BASIS
            for (byte in name.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (byte.toLong() and 0xFFL)
                hash *= FNV_PRIME
            }
            return mix64(hash)
        }
    }
}
