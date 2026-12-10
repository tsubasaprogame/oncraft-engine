package org.oncraft.race.demo

import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltVehicleInput
import org.oncraft.physics.jolt.RaceSimulation
import org.oncraft.physics.jolt.RaceSnapshot
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Thread-safe boundary between the render TCP server and the fixed-step Jolt simulation.
 *
 * Network callbacks only validate a command and publish the desired input through atomics.
 * [stepTick] is the single owner of the [RaceSimulation]: it applies the latest input, runs one
 * fixed 1/60 s step and returns a render snapshot every [publishEveryTicks] ticks.
 */
class RaceDemoSimulation(
    val track: RaceTrack = RaceDemoTrack.create(),
    vehicleConfig: JoltVehicleConfig = JoltVehicleConfig(),
    private val publishEveryTicks: Long = PUBLISH_EVERY_TICKS,
    skinnedEnabled: Boolean = RaceScene.skinnedEnabledFromProperty(),
) : AutoCloseable {
    init {
        require(publishEveryTicks >= 1L) { "publishEveryTicks must be at least 1" }
    }

    private val simulation = RaceSimulation(track = track, vehicleConfig = vehicleConfig)
    private val scene = RaceScene(track, skinnedEnabled)
    private val desiredInput = AtomicReference(JoltVehicleInput.IDLE)
    private val resetRequested = AtomicBoolean(false)

    private var sequence = 0L
    private var closed = false

    val tick: Long
        get() = simulation.tick

    val speed: Float
        get() = simulation.vehicle.speed

    /** Car pose including Euler rotation, world forward and speed for diagnostics/HUD. */
    val carPose: RaceCarPose
        get() = scene.carPose(simulation.snapshot())

    val currentInput: JoltVehicleInput
        get() = desiredInput.get()

    val nextCheckpointId: String?
        get() = simulation.nextCheckpoint?.id

    val lapsCompleted: Int
        get() = simulation.lapsCompleted

    /**
     * Validates a render command and, for [RenderCommandKind.SET_VEHICLE_INPUT], updates the
     * desired input. Out-of-range finite values are clamped; non-finite values reject the whole
     * command and leave the previous input untouched.
     */
    fun handleCommand(command: RenderCommand): CommandAck {
        if (command.schemaVersion != RENDER_SCHEMA_VERSION) {
            return rejection(command, "INCOMPATIBLE_SCHEMA")
        }
        if (command.kind != RenderCommandKind.SET_VEHICLE_INPUT) {
            return rejection(command, "UNSUPPORTED_COMMAND")
        }
        if (command.throttle?.isFinite() == false ||
            command.steer?.isFinite() == false ||
            command.brake?.isFinite() == false
        ) {
            return rejection(command, "INVALID_INPUT")
        }

        val previous = desiredInput.get()
        val next = JoltVehicleInput(
            throttle = command.throttle
                ?.coerceIn(-1.0, 1.0)
                ?.toFloat()
                ?: previous.throttle,
            steer = command.steer
                ?.coerceIn(-1.0, 1.0)
                ?.toFloat()
                ?: previous.steer,
            brake = command.brake
                ?.coerceIn(0.0, 1.0)
                ?.toFloat()
                ?: previous.brake,
            handbrake = command.handbrake
                ?.let { if (it) 1f else 0f }
                ?: previous.handbrake,
        )
        desiredInput.set(next)
        if (command.reset == true) {
            resetRequested.set(true)
        }
        return CommandAck(
            schemaVersion = RENDER_SCHEMA_VERSION,
            commandId = command.commandId,
            accepted = true,
        )
    }

    /** Applies the newest input and runs exactly one fixed physics step. */
    fun stepTick(): RenderSnapshot? {
        checkOpen()
        if (resetRequested.getAndSet(false)) {
            simulation.vehicle.reset(track.startPose)
        }
        val input = desiredInput.get()
        if (simulation.input != input) {
            simulation.input = input
        }
        simulation.step(simulation.fixedStepSeconds)
        if (simulation.tick % publishEveryTicks != 0L) {
            return null
        }
        return nextSnapshot()
    }

    /** Sequence-zero snapshot published as soon as the server accepts a client. */
    fun initialSnapshot(): RenderSnapshot = nextSnapshot()

    fun currentRaceSnapshot(): RaceSnapshot = simulation.snapshot()

    @Synchronized
    override fun close() {
        if (closed) {
            return
        }
        closed = true
        simulation.close()
    }

    private fun nextSnapshot(): RenderSnapshot {
        sequence += 1L
        return scene.snapshot(sequence, simulation.tick, simulation.snapshot())
    }

    private fun checkOpen() {
        check(!closed) { "RaceDemoSimulation is closed" }
    }

    private fun rejection(command: RenderCommand, code: String): CommandAck = CommandAck(
        schemaVersion = RENDER_SCHEMA_VERSION,
        commandId = command.commandId,
        accepted = false,
        code = code,
        message = code,
    )

    companion object {
        /** 60 Hz physics, 30 Hz snapshots. */
        const val PUBLISH_EVERY_TICKS: Long = 2L
    }
}
