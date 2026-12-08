package org.oncraft.app.slices.session.engine

import org.oncraft.engine.EngineApp
import org.oncraft.engine.EngineContext
import org.oncraft.engine.EnginePlugin
import org.oncraft.engine.FrameContext
import org.oncraft.engine.Phase

/**
 * Installs the existing deterministic game steps as [EngineApp] systems.
 *
 * This is intentionally a thin adapter, not a domain rewrite: every system
 * calls the same [LiveGameHost] operation the manual bridge loop used before.
 * The phase order is the contract:
 *
 * `Startup → Input → Command → Simulation → PostSimulation → Extraction → Shutdown`
 *
 * Inside [Phase.Extraction] the snapshot is published before pending landing
 * is completed, matching the old `onTickBatchDone → completePendingLanding`
 * order. Extracting is not part of simulation, so snapshots never precede the
 * tick that produced them.
 */
class CoreGamePlugin(
    private val host: LiveGameHost,
) : EnginePlugin {

    override val id: String = "oncraft.core-game"

    private var started = false
    private var frameActive = false
    private var inputSeen = false
    private var commandSeen = false
    private var simulationSeen = false
    private var postSimulationSeen = false
    private var snapshotPublished = false

    /** Ticks actually run by the most recent frame. */
    var lastRanTicks: Int = 0
        private set

    override fun install(context: EngineContext) {
        context.addSystem(Phase.Startup, ORDER_STARTUP, SYSTEM_STARTUP) {
            check(!started) { "CoreGamePlugin startup ran twice" }
            started = true
        }

        context.addSystem(Phase.Input, ORDER_INPUT, SYSTEM_INPUT) {
            beginFrame()
        }

        context.addSuspendSystem(Phase.Command, ORDER_COMMAND, SYSTEM_COMMAND) {
            check(frameActive && inputSeen) {
                "Command phase requires a frame started by the Input phase"
            }
            check(!commandSeen) { "Command phase ran twice in one frame" }
            host.applyCommands()
            commandSeen = true
        }

        context.addSystem(Phase.Simulation, ORDER_SIMULATION, SYSTEM_SIMULATION) {
            check(started) { "Simulation phase requires CoreGamePlugin startup" }
            check(frameActive && commandSeen) {
                "Simulation phase requires Input and Command phases"
            }
            check(!simulationSeen) { "Simulation phase ran twice in one frame" }
            val ranTicks = host.simulate()
            check(ranTicks >= 0) { "LiveGameHost.simulate() returned $ranTicks" }
            lastRanTicks = ranTicks
            simulationSeen = true
        }

        context.addSystem(Phase.PostSimulation, ORDER_POST, SYSTEM_POST) {
            check(simulationSeen) { "PostSimulation phase requires the Simulation phase" }
            check(!postSimulationSeen) { "PostSimulation phase ran twice in one frame" }
            host.afterSimulation(lastRanTicks)
            postSimulationSeen = true
        }

        context.addSystem(Phase.Extraction, ORDER_EXTRACTION_SNAPSHOT, SYSTEM_EXTRACTION_SNAPSHOT) {
            check(postSimulationSeen) { "Snapshot extraction requires PostSimulation" }
            check(!snapshotPublished) { "Snapshot extraction ran twice in one frame" }
            host.publishSnapshot(lastRanTicks)
            snapshotPublished = true
        }

        context.addSuspendSystem(
            Phase.Extraction,
            ORDER_EXTRACTION_FINALIZE,
            SYSTEM_EXTRACTION_FINALIZE,
        ) {
            check(snapshotPublished) { "Landing completion requires the extraction snapshot" }
            host.completeExtraction(lastRanTicks)
            frameActive = false
        }

        context.addSystem(Phase.Shutdown, ORDER_SHUTDOWN, SYSTEM_SHUTDOWN) {
            frameActive = false
            started = false
            host.shutdown()
        }
    }

    private fun beginFrame() {
        check(!frameActive) {
            "The previous engine frame did not reach the Extraction phase"
        }
        frameActive = true
        inputSeen = true
        commandSeen = false
        simulationSeen = false
        postSimulationSeen = false
        snapshotPublished = false
        lastRanTicks = 0
    }

    companion object {
        const val SYSTEM_STARTUP: String = "core-game.startup"
        const val SYSTEM_INPUT: String = "core-game.input"
        const val SYSTEM_COMMAND: String = "core-game.command"
        const val SYSTEM_SIMULATION: String = "core-game.simulation"
        const val SYSTEM_POST: String = "core-game.post-simulation"
        const val SYSTEM_EXTRACTION_SNAPSHOT: String = "core-game.extraction.snapshot"
        const val SYSTEM_EXTRACTION_FINALIZE: String = "core-game.extraction.finalize"
        const val SYSTEM_SHUTDOWN: String = "core-game.shutdown"

        const val ORDER_STARTUP: Int = 0
        const val ORDER_INPUT: Int = 0
        const val ORDER_COMMAND: Int = 0
        const val ORDER_SIMULATION: Int = 0
        const val ORDER_POST: Int = 0
        const val ORDER_EXTRACTION_SNAPSHOT: Int = 0
        const val ORDER_EXTRACTION_FINALIZE: Int = 10
        const val ORDER_SHUTDOWN: Int = 0
    }
}

/**
 * Built app plus lifecycle guards for the live bridge.
 *
 * The driver is deliberately small: it only supplies [FrameContext.tick] and
 * turns re-entrant frame calls into an explicit error instead of a silent
 * double tick.
 */
class LiveGameEngine private constructor(
    val app: EngineApp,
    val plugin: CoreGamePlugin,
    private val host: LiveGameHost,
) {
    private var started = false
    private var frameRunning = false

    /** Ticks run by [runFrame]'s last completed frame. */
    val lastRanTicks: Int get() = plugin.lastRanTicks

    /** Runs Startup systems once. */
    suspend fun start() {
        check(!started) { "LiveGameEngine.start called twice" }
        app.startSuspend(FrameContext(host.currentTick()))
        started = true
    }

    /** Runs one Input → … → Extraction frame and returns the ticks it simulated. */
    suspend fun runFrame(): Int {
        check(started) { "LiveGameEngine.start must run before runFrame" }
        check(!frameRunning) { "LiveGameEngine.runFrame is not reentrant" }
        frameRunning = true
        try {
            app.runFrameSuspend(FrameContext(host.currentTick()))
            return lastRanTicks
        } finally {
            frameRunning = false
        }
    }

    /** Runs Shutdown systems once. Safe to call when start never completed. */
    suspend fun shutdown() {
        if (!started) return
        started = false
        app.shutdownSuspend(FrameContext(host.currentTick()))
    }

    companion object {
        fun create(host: LiveGameHost): LiveGameEngine {
            val plugin = CoreGamePlugin(host)
            val app = EngineApp.builder()
                .addPlugin(plugin)
                .build()
            return LiveGameEngine(app, plugin, host)
        }
    }
}
