package org.oncraft.procgen

/**
 * One entry of a [WeightedTable].
 *
 * @property value payload returned by a weighted pick or a roll.
 * @property weight positive, finite selection weight. Higher values are selected more often.
 * @property minCount minimum number of copies emitted by [WeightedTable.roll]. May be zero.
 * @property maxCount inclusive maximum number of copies, or `null` for exactly [minCount].
 */
data class WeightedEntry<T>(
    val value: T,
    val weight: Double,
    val minCount: Int = 1,
    val maxCount: Int? = null,
) {
    init {
        require(weight > 0.0 && weight.isFinite()) {
            "Weighted entry weight must be positive and finite, got $weight"
        }
        require(minCount >= 0) { "minCount must be non-negative, got $minCount" }
        require(maxCount == null || maxCount >= minCount) {
            "maxCount must be null or >= minCount ($minCount), got $maxCount"
        }
    }

    /** Inclusive upper count; `minCount` when no explicit range was supplied. */
    val effectiveMaxCount: Int
        get() = maxCount ?: minCount

    /** True when [minCount] and [effectiveMaxCount] differ, so rolling consumes randomness. */
    val hasVariableCount: Boolean
        get() = effectiveMaxCount != minCount
}

/** Result of rolling one [WeightedEntry]: the payload and how many copies were selected. */
data class WeightedRoll<T>(
    val value: T,
    val count: Int,
) {
    init {
        require(count >= 0) { "Roll count must be non-negative, got $count" }
    }
}

/**
 * Deterministic weighted selection table.
 *
 * Selection uses cumulative weights in **input order**, so a chosen entry depends only on the
 * entries, their order, the [SeededRandom] position and the algorithm below. It does not use a hash
 * map, sorting or any platform RNG.
 *
 * Counts are rolled independently for every entry in input order:
 * * fixed counts (`minCount == maxCount`) consume no randomness;
 * * variable counts consume exactly one [SeededRandom.nextInt] call;
 * * a count of zero is allowed and simply emits no copies.
 */
class WeightedTable<T>(entries: List<WeightedEntry<T>>) {

    /** Defensive copy of the entries in their original input order. */
    val entries: List<WeightedEntry<T>> = entries.toList()

    private val cumulativeWeights: DoubleArray

    /** Sum of all entry weights, in input order. Finite by construction. */
    val totalWeight: Double

    init {
        require(this.entries.isNotEmpty()) { "WeightedTable must contain at least one entry" }
        val cumulative = DoubleArray(this.entries.size)
        var sum = 0.0
        for (index in this.entries.indices) {
            sum += this.entries[index].weight
            require(sum.isFinite()) { "Total weight overflowed at entry $index" }
            cumulative[index] = sum
        }
        cumulativeWeights = cumulative
        totalWeight = sum
    }

    /**
     * Returns the selected entry index. The result is in `0 until entries.size`; ties are resolved
     * by input order because the cumulative array is strictly increasing.
     */
    fun pickIndex(rng: SeededRandom): Int {
        val point = rng.nextDouble() * totalWeight
        for (index in cumulativeWeights.indices) {
            if (point < cumulativeWeights[index]) return index
        }
        // nextDouble() is < 1.0, so this is a defensive fallback for tiny floating-point rounding.
        return entries.lastIndex
    }

    /** Returns the selected payload. */
    fun pick(rng: SeededRandom): T = entries[pickIndex(rng)].value

    /**
     * Rolls the copy count for [entry] in `minCount..effectiveMaxCount` (inclusive).
     *
     * Fixed counts return immediately without consuming randomness. Callers that need the
     * deterministic table order should use [rollCounts]; callers that only need a flat list should
     * use [roll].
     */
    fun rollCount(entry: WeightedEntry<T>, rng: SeededRandom): Int {
        val min = entry.minCount
        val max = entry.effectiveMaxCount
        if (min == max) return min
        // Inclusive span in Long: `max - min + 1` overflows Int for 0..Int.MAX_VALUE.
        val span = max.toLong() - min.toLong() + 1L
        return (min.toLong() + rng.nextLong(span)).toInt()
    }

    /** Rolls every entry in input order and keeps zero-count entries in the result. */
    fun rollCounts(rng: SeededRandom): List<WeightedRoll<T>> =
        entries.map { entry -> WeightedRoll(entry.value, rollCount(entry, rng)) }

    /** Rolls every entry in input order and expands counts into a flat list. */
    fun roll(rng: SeededRandom): List<T> {
        val result = ArrayList<T>()
        for (entry in entries) {
            val count = rollCount(entry, rng)
            repeat(count) { result += entry.value }
        }
        return result
    }
}

/** Convenience overload that builds a table from [entries] and picks once. */
fun <T> weightedPick(entries: List<WeightedEntry<T>>, rng: SeededRandom): T =
    WeightedTable(entries).pick(rng)

/** Convenience overload for an existing table. */
fun <T> weightedPick(table: WeightedTable<T>, rng: SeededRandom): T = table.pick(rng)
