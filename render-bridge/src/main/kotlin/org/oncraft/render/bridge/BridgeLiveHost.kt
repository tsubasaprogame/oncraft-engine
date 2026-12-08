package org.oncraft.render.bridge

import org.oncraft.app.slices.session.GameLoop
import org.oncraft.app.slices.session.engine.LiveGameHost
import org.oncraft.session.api.FlightSession

/**
 * Live-bridge adapter for the engine schedule.
 *
 * Owns the same [GameLoop] the manual path used: fixed 30 Hz accumulator,
 * single-threaded ticks and no wall clock inside simulation. The host only
 * exposes the boundaries the [org.oncraft.engine.Schedule] calls:
 *
 * - Command → [BridgeRuntime.drainCommands] (the existing `CommandGate` boundary),
 * - Simulation → [GameLoop.runOnce],
 * - PostSimulation → aggregate/reputation callback,
 * - Extraction → snapshot publish, then pending landing.
 *
 * Keeping [GameLoop] untouched is what preserves tick, save and replay parity
 * with the legacy loop; the schedule wraps it rather than reimplementing it.
 */
class BridgeLiveHost(
    private val tickSource: () -> FlightSession?,
    private val runtime: BridgeRuntime,
    isPaused: () -> Boolean = { false },
    timeScale: () -> Double = { 1.0 },
    private val onWorldTick: (FlightSession, Long) -> Unit = { _, _ -> },
    private val onShutdown: () -> Unit = {},
) : LiveGameHost {

    private var lastTicked: FlightSession? = null

    private val loop = GameLoop(
        tickSource = tickSource,
        isPaused = isPaused,
        timeScale = timeScale,
        onTick = { lastTicked = it },
    )

    override fun currentTick(): Long = tickSource()?.gameTime?.tick ?: 0L

    override suspend fun applyCommands() {
        runtime.drainCommands()
    }

    override fun simulate(): Int {
        lastTicked = null
        return loop.runOnce()
    }

    override fun afterSimulation(ranTicks: Int) {
        if (ranTicks <= 0) return
        lastTicked?.let { onWorldTick(it, it.gameTime.tick) }
    }

    override fun publishSnapshot(ranTicks: Int) {
        if (ranTicks > 0) runtime.publishSnapshot()
    }

    override suspend fun completeExtraction(ranTicks: Int) {
        runtime.completePendingLanding()
    }

    override fun shutdown() {
        stop()
        onShutdown()
    }

    /** Stops the host loop after the current step (shutdown hook / cleanup). */
    fun stop() {
        loop.stop()
    }
}
