package org.oncraft.streaming

/**
 * Stable, read-only diagnostics snapshot of a [WorldStreamer].
 *
 * Counters are cumulative since construction. [loadsLastTick] and [unloadsLastTick] describe the
 * most recent [WorldStreamer.update] and never exceed the configured budgets. [toText] is a stable
 * human-readable layout for tests and logs; it is not a machine format.
 */
data class StreamingStats(
    val tick: Long,
    val resident: Int,
    val visible: Int,
    val loading: Int,
    val pinned: Int,
    val requested: Long,
    val completed: Long,
    val failed: Long,
    val cancelled: Long,
    val unloaded: Long,
    val retried: Long,
    val loadsLastTick: Int,
    val unloadsLastTick: Int,
    val maxLoadsPerTick: Int,
    val maxUnloadsPerTick: Int,
    val maxResidentCells: Int,
) {
    fun toText(): String = buildString {
        append("tick=").append(tick).append('\n')
        append("resident=").append(resident)
        append(" visible=").append(visible)
        append(" loading=").append(loading)
        append(" pinned=").append(pinned).append('\n')
        append("requested=").append(requested)
        append(" completed=").append(completed)
        append(" failed=").append(failed)
        append(" cancelled=").append(cancelled)
        append(" unloaded=").append(unloaded)
        append(" retried=").append(retried).append('\n')
        append("loadsLastTick=").append(loadsLastTick).append('/').append(maxLoadsPerTick)
        append(" unloadsLastTick=").append(unloadsLastTick).append('/').append(maxUnloadsPerTick)
        append(" maxResident=").append(maxResidentCells)
    }
}
