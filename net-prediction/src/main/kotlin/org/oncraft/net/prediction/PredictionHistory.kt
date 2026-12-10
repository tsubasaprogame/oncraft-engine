package org.oncraft.net.prediction

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.PlayerWorldState
import java.util.TreeMap

/**
 * One locally applied input frame.
 *
 * [tick] is the predicted tick the commands were applied at: the world step consumes them and
 * moves the state to `tick + 1`. The list is kept in the original command order because later
 * commands of the same type overwrite earlier ones.
 */
data class PredictedInput(
    val tick: Long,
    val commands: List<NetCommand>,
) {
    init {
        require(tick >= 0L) { "PredictedInput tick must be non-negative, got $tick" }
    }
}

/**
 * Bounded, per-tick record of locally applied inputs and the predicted local state at that tick.
 *
 * Entries are keyed by tick and must be recorded in strictly increasing order. The oldest entry is
 * dropped when [capacity] is exceeded. The recorded state is refreshed during replay, so a later
 * reconciliation measures error against the trajectory the client actually predicted.
 */
class PredictionHistory(val capacity: Int) {
    private data class Entry(
        val input: PredictedInput,
        var stateAtTick: PlayerWorldState,
    )

    private val entries = TreeMap<Long, Entry>()

    init {
        require(capacity in 1..PredictionConfig.MAX_HISTORY_TICKS) {
            "capacity must be in 1..${PredictionConfig.MAX_HISTORY_TICKS}, got $capacity"
        }
    }

    val size: Int get() = entries.size

    val oldestTick: Long? get() = if (entries.isEmpty()) null else entries.firstKey()

    val newestTick: Long? get() = if (entries.isEmpty()) null else entries.lastKey()

    /**
     * Records [input] and the local state at the input tick.
     *
     * The tick must be greater than the newest recorded tick; a repeated or rewound tick fails so
     * one frame cannot be applied twice.
     */
    fun record(input: PredictedInput, stateAtTick: PlayerWorldState): Result<Unit> {
        if (entries.isNotEmpty()) {
            val newest = entries.lastKey()
            if (input.tick <= newest) {
                return Result.Failure(
                    OnCraftError.ValidationError(
                        "Prediction history ticks must increase: got ${input.tick} after $newest",
                    ),
                )
            }
        }
        entries[input.tick] = Entry(input, stateAtTick)
        while (entries.size > capacity) {
            entries.remove(entries.firstKey())
        }
        return Result.Success(Unit)
    }

    /** Local state at [tick], or `null` when the tick is outside the retained window. */
    fun stateAt(tick: Long): PlayerWorldState? = entries[tick]?.stateAtTick

    /** Recorded input at [tick], or `null`. */
    fun inputAt(tick: Long): PredictedInput? = entries[tick]?.input

    /** Refreshes the recorded state for an existing entry. Returns false for a missing tick. */
    internal fun updateStateAt(tick: Long, stateAtTick: PlayerWorldState): Boolean {
        val entry = entries[tick] ?: return false
        entry.stateAtTick = stateAtTick
        return true
    }

    /** Drops entries with a tick lower than [tick]. Returns the number removed. */
    fun discardBefore(tick: Long): Int {
        var removed = 0
        while (entries.isNotEmpty()) {
            val oldest = entries.firstKey()
            if (oldest >= tick) break
            entries.remove(oldest)
            removed += 1
        }
        return removed
    }

    /** True when every tick in `[startInclusive, endExclusive)` is recorded. */
    fun hasEntries(startInclusive: Long, endExclusive: Long): Boolean {
        if (startInclusive < 0L || endExclusive < startInclusive) return false
        val length = endExclusive - startInclusive
        if (length > capacity) return false
        var tick = startInclusive
        while (tick < endExclusive) {
            if (!entries.containsKey(tick)) return false
            tick += 1
        }
        return true
    }

    /** Recorded inputs in `[startInclusive, endExclusive)`, ascending. */
    fun inputsInRange(startInclusive: Long, endExclusive: Long): List<PredictedInput> {
        if (endExclusive <= startInclusive) return emptyList()
        return entries.subMap(startInclusive, true, endExclusive, false).values.map { it.input }
    }

    fun clear() {
        entries.clear()
    }
}
