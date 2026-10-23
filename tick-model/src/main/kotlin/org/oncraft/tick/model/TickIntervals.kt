package org.oncraft.tick.model

/**
 * Helpers for computing tick intervals from real-world units.
 *
 * All intervals are in ticks, not seconds.
 * `LOGIC_HZ` from TickConfig is the source of truth for ticks per second.
 */
object TickIntervals {

    /**
     * Convert real seconds to ticks.
     *
     * Example: realSeconds(1, 30) = 30 ticks (1 second at 30 Hz).
     * Uses TickConfig.LOGIC_HZ by default.
     */
    fun realSeconds(seconds: Int, ticksPerSecond: Int = TickConfig.LOGIC_HZ): Int =
        seconds * ticksPerSecond

    /**
     * Convert combat turns to ticks.
     *
     * 1 combat turn = 2 ticks (by convention, TD-156).
     * This is a GAME DESIGN constant, NOT derived from LOGIC_HZ.
     * If LOGIC_HZ changes, combatTurns() does NOT need to change.
     *
     * Example: combatTurns(1) = 2 ticks.
     */
    fun combatTurns(turns: Int): Int = turns * 2
}
