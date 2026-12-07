package org.oncraft.engine

/**
 * A system registered by a plugin. Instances come from
 * [EngineContext.addSystem]; the action itself is internal so the schedule
 * cannot be mutated after the app is built.
 */
class ScheduledSystem internal constructor(
    val phase: Phase,
    val order: Int,
    val id: String,
    internal val action: (FrameContext) -> Unit,
) {
    override fun toString(): String =
        "ScheduledSystem(phase=$phase, order=$order, id=$id)"
}

/**
 * Immutable deterministic system schedule.
 *
 * Systems are sorted by phase ordinal, then [ScheduledSystem.order], then id.
 * [runFrame] executes them sequentially on the calling thread; no parallelism
 * is introduced, so a run is fully reproducible for a given system set.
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
        for (system in byPhase.getValue(phase)) {
            system.action(frame)
        }
    }

    /**
     * Runs the per-frame phases in [Phase] declaration order.
     *
     * [Phase.Startup] and [Phase.Shutdown] are lifecycle hooks, not frame
     * phases: they run once via [EngineApp.start] and [EngineApp.shutdown].
     */
    fun runFrame(frame: FrameContext) {
        for (phase in FRAME_PHASES) {
            runPhase(phase, frame)
        }
    }

    /** Runs every registered system, including lifecycle phases. */
    fun runAll(frame: FrameContext) {
        for (system in ordered) {
            system.action(frame)
        }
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
