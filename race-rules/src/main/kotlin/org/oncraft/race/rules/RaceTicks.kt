package org.oncraft.race.rules

import java.util.Locale

/**
 * Lap and split times are stored as whole simulation ticks. The race demo and the Jolt physics
 * layer both run at a fixed 60 Hz, so one tick is 1/60 s.
 */
object RaceTicks {
    const val TICKS_PER_SECOND: Long = 60L

    fun toSeconds(ticks: Long): Double = ticks.toDouble() / TICKS_PER_SECOND.toDouble()

    /** Human-readable seconds, or `-` when the lap has not been set yet. */
    fun formatSeconds(ticks: Long?): String =
        if (ticks == null) "-" else String.format(Locale.ROOT, "%.3f", toSeconds(ticks))
}
