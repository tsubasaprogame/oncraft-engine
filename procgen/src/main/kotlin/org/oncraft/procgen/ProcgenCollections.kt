package org.oncraft.procgen

/**
 * Deterministic collection helpers.
 *
 * Every function consumes [SeededRandom] values in a fixed order and never mutates the caller's
 * list. The same input list, list order and RNG position always produce the same output.
 */
object ProcgenCollections {

    /**
     * Fisher-Yates shuffle into a new list. The source list is not modified.
     *
     * The loop walks indices from `lastIndex` down to `1`; each step draws one
     * `nextInt(i + 1)`. Empty and single-element lists return a new list and consume no randomness.
     * Complexity: `O(n)` time, `O(n)` extra space.
     */
    fun <T> shuffle(source: List<T>, rng: SeededRandom): List<T> {
        val result = source.toMutableList()
        for (i in result.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = result[i]
            result[i] = result[j]
            result[j] = tmp
        }
        return result
    }

    /**
     * Returns one uniformly selected element, or `null` for an empty list.
     *
     * A non-empty list consumes exactly one `nextInt(size)` draw. The source list is unchanged.
     */
    fun <T> sample(source: List<T>, rng: SeededRandom): T? {
        if (source.isEmpty()) return null
        return source[rng.nextInt(source.size)]
    }

    /**
     * Returns [count] distinct elements in selection order using a partial Fisher-Yates shuffle.
     * The source list is not modified. The output itself is a new list.
     *
     * [count] must be in `0..source.size`. A count of zero returns an empty list without consuming
     * randomness. Complexity: `O(count)` time, `O(n)` extra space.
     */
    fun <T> sampleWithoutReplacement(
        source: List<T>,
        count: Int,
        rng: SeededRandom,
    ): List<T> {
        require(count >= 0) { "count must be non-negative, got $count" }
        require(count <= source.size) {
            "count must not exceed source size: count=$count size=${source.size}"
        }
        if (count == 0) return emptyList()

        val pool = source.toMutableList()
        val result = ArrayList<T>(count)
        for (i in 0 until count) {
            val j = i + rng.nextInt(pool.size - i)
            val tmp = pool[i]
            pool[i] = pool[j]
            pool[j] = tmp
            result += pool[i]
        }
        return result
    }
}
