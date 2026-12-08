package org.oncraft.app.slices.session.engine

/**
 * Adapter between the deterministic [org.oncraft.engine.Schedule] and the
 * existing live game loop.
 *
 * The host owns the wall-clock and transport boundary; the engine schedule
 * only calls these hooks in phase order. Implementations must run on a single
 * game thread — the schedule never runs systems in parallel.
 *
 * The contract preserves the pre-engine loop order:
 * commands → fixed-step simulation → post-simulation aggregate → snapshot →
 * pending landing.
 */
interface LiveGameHost {

    /** Tick stamped into [org.oncraft.engine.FrameContext]; 0 when no session exists. */
    fun currentTick(): Long = 0L

    /**
     * Command boundary: drains pending transport commands and applies them to
     * the current session, exactly as `CommandGate` did before simulation.
     */
    suspend fun applyCommands()

    /**
     * Runs the fixed-step accumulator once. Returns the number of logic ticks
     * that actually ran (0 when paused, planning or without a session).
     */
    fun simulate(): Int

    /** Called once after [simulate] when the batch ran at least one tick. */
    fun afterSimulation(ranTicks: Int) = Unit

    /** Publishes the extraction snapshot for a batch that ran ticks. */
    fun publishSnapshot(ranTicks: Int) = Unit

    /** Finishes pending landing/docking after the snapshot, publishing if needed. */
    suspend fun completeExtraction(ranTicks: Int) = Unit

    /** Stops the host loop. Domain resources are closed by the caller. */
    fun shutdown() = Unit
}
