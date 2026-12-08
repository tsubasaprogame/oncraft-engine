package org.oncraft.engine

/**
 * A system registered by a plugin. Instances come from
 * [EngineContext.addSystem] or [EngineContext.addSuspendSystem]; the action
 * itself is internal so the schedule cannot be mutated after the app is built.
 */
class ScheduledSystem internal constructor(
    val phase: Phase,
    val order: Int,
    val id: String,
    private val syncAction: ((FrameContext) -> Unit)?,
    private val suspendAction: (suspend (FrameContext) -> Unit)?,
) {
    init {
        require((syncAction == null) != (suspendAction == null)) {
            "System '$id' must have exactly one action"
        }
    }

    /** True when the system was registered with [EngineContext.addSuspendSystem]. */
    val isSuspending: Boolean get() = suspendAction != null

    internal fun runSynchronous(frame: FrameContext) {
        val action = syncAction
            ?: throw EngineConfigurationException(
                "System '$id' is suspending; run it with a suspend schedule runner",
            )
        action(frame)
    }

    internal suspend fun run(frame: FrameContext) {
        val suspending = suspendAction
        if (suspending != null) suspending(frame) else syncAction!!.invoke(frame)
    }

    override fun toString(): String =
        "ScheduledSystem(phase=$phase, order=$order, id=$id, suspending=$isSuspending)"
}

/**
 * Immutable deterministic system schedule.
 *
 * Systems are sorted by phase ordinal, then [ScheduledSystem.order], then id.
 * [runFrame] executes them sequentially on the calling thread; no parallelism
 * is introduced, so a run is fully reproducible for a given system set.
 *
 * Suspend systems are opt-in for hosts that already run inside a coroutine
 * (the live bridge drains its suspend command boundary). They are still
 * executed one at a time in the same order; [runFrameSuspend] is the suspend
 * counterpart of [runFrame].
 */
class Schedule internal constructor(systems: List<ScheduledSystem>) {
    private val ordered: List<ScheduledSystem> = systems.sortedWith(SYSTEM_ORDER)

    private val byPhase: Map<Phase, List<ScheduledSystem>> =
        Phase.entries.associateWith { phase -> ordered.filter { it.phase == phase } }

    /** All systems in execution order. */
    val systems: List<ScheduledSystem> get() = ordered

    /** Systems registered for [phase], in execution order. */
    fun systems(phase: Phase): List<ScheduledSystem> = byPhase.getValue(phase)

    /** Runs only systems registered for [phase], in deterministic order. */
    fun runPhase(phase: Phase, frame: FrameContext) {
        val systems = byPhase.getValue(phase)
        rejectSuspending(systems) { "Phase $phase" }
        for (system in systems) {
            system.runSynchronous(frame)
        }
    }

    /** Suspend counterpart of [runPhase]; runs sync and suspend systems in order. */
    suspend fun runPhaseSuspend(phase: Phase, frame: FrameContext) {
        for (system in byPhase.getValue(phase)) {
            system.run(frame)
        }
    }

    /**
     * Runs the per-frame phases in [Phase] declaration order.
     *
     * [Phase.Startup] and [Phase.Shutdown] are lifecycle hooks, not frame
     * phases: they run once via [EngineApp.start] and [EngineApp.shutdown].
     */
    fun runFrame(frame: FrameContext) {
        rejectSuspending(ordered.filter { it.phase in FRAME_PHASES }) { "Frame schedule" }
        for (phase in FRAME_PHASES) {
            runPhase(phase, frame)
        }
    }

    /** Suspend counterpart of [runFrame]. */
    suspend fun runFrameSuspend(frame: FrameContext) {
        for (phase in FRAME_PHASES) {
            runPhaseSuspend(phase, frame)
        }
    }

    /** Runs every registered system, including lifecycle phases. */
    fun runAll(frame: FrameContext) {
        rejectSuspending(ordered) { "Full schedule" }
        for (system in ordered) {
            system.runSynchronous(frame)
        }
    }

    /** Suspend counterpart of [runAll]. */
    suspend fun runAllSuspend(frame: FrameContext) {
        for (system in ordered) {
            system.run(frame)
        }
    }

    private fun rejectSuspending(
        systems: List<ScheduledSystem>,
        scope: () -> String,
    ) {
        val first = systems.firstOrNull { it.isSuspending } ?: return
        throw EngineConfigurationException(
            "${scope()} contains suspending system '${first.id}'; " +
                "use the suspend schedule runner",
        )
    }

    private companion object {
        val FRAME_PHASES: List<Phase> = listOf(
            Phase.Input,
            Phase.Command,
            Phase.Simulation,
            Phase.PostSimulation,
            Phase.Extraction,
        )

        val SYSTEM_ORDER: Comparator<ScheduledSystem> =
            compareBy<ScheduledSystem> { it.phase.ordinal }
                .thenBy { it.order }
                .thenBy { it.id }
    }
}
