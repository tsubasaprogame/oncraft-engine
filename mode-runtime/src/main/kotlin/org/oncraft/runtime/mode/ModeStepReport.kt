package org.oncraft.runtime.mode

/** Role of a registered mode in the host at the moment of a step. */
enum class ModeRole {
    /** The mode is simulated at [RuntimeModeConfig.tickEveryTicks] and may render. */
    ACTIVE,

    /** The mode is simulated at [RuntimeModeConfig.backgroundTickEveryTicks] and never renders. */
    BACKGROUND,

    /** The mode is explicitly suspended: no ECS tick, no render, no scoped events. */
    SUSPENDED,
}

/**
 * Per-mode outcome of one [ModeHost.step].
 *
 * [ticked] is true only when this mode advanced on the host tick. [ecsTicked]
 * additionally requires that the mode owns ECS. [renderAllowed] is true only
 * when the mode ticked and its render policy permits publication on this tick.
 */
data class ModeTickResult(
    val mode: RuntimeModeId,
    val role: ModeRole,
    val ticked: Boolean,
    val ecsTicked: Boolean,
    val systemsRun: Int,
    val appliedCommands: Int,
    val renderAllowed: Boolean,
    val eventsPublished: Int = 0,
)

/**
 * Deterministic summary of one host tick.
 *
 * [results] contains one entry per registered mode, sorted by [RuntimeModeId].
 * [ticksRun] is the number of modes that actually advanced. [eventCounts]
 * contains only modes whose scoped event scope published at least one event
 * during this step, sorted by id.
 */
data class ModeStepReport(
    val tick: Long,
    val activeMode: RuntimeModeId?,
    val ticksRun: Int,
    val renderAllowed: Boolean,
    val results: List<ModeTickResult>,
    val eventCounts: Map<RuntimeModeId, Int> = emptyMap(),
) {
    fun result(mode: RuntimeModeId): ModeTickResult? =
        results.firstOrNull { it.mode == mode }
}
