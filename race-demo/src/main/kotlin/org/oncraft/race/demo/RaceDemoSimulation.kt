package org.oncraft.race.demo

import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltVehicleInput
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.RaceSimulation
import org.oncraft.physics.jolt.RaceSnapshot
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.physics.jolt.Vec3
import org.oncraft.race.rules.DriverObservation
import org.oncraft.race.rules.DriverPoint
import org.oncraft.race.rules.RaceCarProgress
import org.oncraft.race.rules.RaceEvent
import org.oncraft.race.rules.RacePhase
import org.oncraft.race.rules.RaceRulesConfig
import org.oncraft.race.rules.RaceSession
import org.oncraft.race.rules.RaceStanding
import org.oncraft.race.rules.WaypointDriver
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderRaceHud
import org.oncraft.render.api.RenderRacePhase
import org.oncraft.render.api.RenderSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Thread-safe boundary between the render TCP server and the fixed-step Jolt simulation.
 *
 * Network callbacks only validate a command and publish the desired input through atomics.
 * [stepTick] is the single owner of the [RaceSimulation] instances: it applies the latest input,
 * runs one fixed 1/60 s step for the player and every AI opponent, advances the pure [RaceSession]
 * rules by one explicit tick and returns a render snapshot every [publishEveryTicks] ticks.
 *
 * AI opponents are ghost cars: each one owns an independent [RaceSimulation] on the same track.
 * The car collision layer never collides with another car, so opponents neither push nor block
 * the player or each other.
 */
class RaceDemoSimulation(
    val track: RaceTrack = RaceDemoTrack.create(),
    val vehicleConfig: JoltVehicleConfig = JoltVehicleConfig(),
    private val publishEveryTicks: Long = PUBLISH_EVERY_TICKS,
    skinnedEnabled: Boolean = RaceScene.skinnedEnabledFromProperty(),
    val rulesConfig: RaceRulesConfig = RaceRulesConfig(
        lapCount = DEFAULT_LAP_COUNT,
        checkpointCount = track.orderedCheckpoints.size,
        countdownTicks = DEFAULT_COUNTDOWN_TICKS,
    ),
    val botCount: Int = 0,
    val modelConfig: RaceModelConfig = RaceModelConfig.EMPTY,
) : AutoCloseable {
    private val simulation = RaceSimulation(track = track, vehicleConfig = vehicleConfig)
    private val scene = RaceScene(track, skinnedEnabled, vehicleConfig, modelConfig)
    private val raceSession = RaceSession(rulesConfig)

    init {
        require(publishEveryTicks >= 1L) { "publishEveryTicks must be at least 1" }
        require(botCount in 0..MAX_BOTS) {
            "botCount must be in 0..$MAX_BOTS, got $botCount"
        }
        require(rulesConfig.checkpointCount == track.orderedCheckpoints.size) {
            "RaceRulesConfig.checkpointCount (${rulesConfig.checkpointCount}) must match " +
                "the track checkpoint count (${track.orderedCheckpoints.size})"
        }
    }

    private val bots: List<BotCar> = createBots(vehicleConfig)
    private val desiredInput = AtomicReference(JoltVehicleInput.IDLE)
    private val resetRequested = AtomicBoolean(false)
    private val pendingRaceEvents = ArrayDeque<RaceEvent>()

    private var sequence = 0L
    private var rulesTick = 0L
    private var closed = false
    private var lastAppliedInput = JoltVehicleInput.IDLE

    /**
     * Deterministic visual rolling angle per player wheel: forward distance / radius.
     * Size is max(manifest wheels, physics wheels) in manifest mode, otherwise the physics
     * wheel count. Manifest wheels are advanced by manifest list position.
     */
    private val wheelSpinRadians = DoubleArray(
        RaceTruckModelGeometry.wheelSpinCount(vehicleConfig, modelConfig),
    )
    private val wheelSpinRadii = RaceTruckModelGeometry.wheelSpinRadii(vehicleConfig, modelConfig)

    init {
        // Register the initial grid at tick zero. With countdownTicks = 0 this also starts the
        // race clock; with a countdown it only establishes the COUNTDOWN phase.
        registerGrid()
    }

    val tick: Long
        get() = simulation.tick

    val speed: Float
        get() = simulation.vehicle.speed

    /** Car pose including Euler rotation, world forward and speed for diagnostics/HUD. */
    val carPose: RaceCarPose
        get() = scene.carPose(simulation.snapshot())

    /** Last input received from the client, even while a countdown gates it. */
    val currentInput: JoltVehicleInput
        get() = desiredInput.get()

    /** Input actually applied to the player car on the latest tick (IDLE during countdown). */
    val appliedInput: JoltVehicleInput
        get() = lastAppliedInput

    val nextCheckpointId: String?
        get() = simulation.nextCheckpoint?.id

    val lapsCompleted: Int
        get() = simulation.lapsCompleted

    val racePhase: RacePhase
        get() = raceSession.phase

    val countdownRemainingTicks: Long
        get() = raceSession.countdownRemainingTicks

    val lastLapTicks: Long?
        get() = raceSession.car(RaceScene.CAR_ID)?.lastLapTicks

    val bestLapTicks: Long?
        get() = raceSession.car(RaceScene.CAR_ID)?.bestLapTicks

    val playerFinished: Boolean
        get() = raceSession.car(RaceScene.CAR_ID)?.finished == true

    val standings: List<RaceStanding>
        get() = raceSession.standings()

    val botIds: List<String>
        get() = bots.map { it.id }

    /** Latest physics snapshots of the AI opponents, in stable bot id order. */
    fun botRaceSnapshots(): Map<String, RaceSnapshot> =
        bots.associateTo(LinkedHashMap()) { it.id to it.simulation.snapshot() }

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

    /** Applies the newest input and runs exactly one fixed physics step for every car. */
    fun stepTick(): RenderSnapshot? {
        checkOpen()
        if (resetRequested.getAndSet(false)) {
            resetCars()
        }

        val phaseForThisStep = raceSession.phase
        val playerInput = if (phaseForThisStep == RacePhase.RACING) {
            desiredInput.get()
        } else {
            JoltVehicleInput.IDLE
        }
        lastAppliedInput = playerInput
        if (simulation.input != playerInput) {
            simulation.input = playerInput
        }

        for (bot in bots) {
            val input = if (phaseForThisStep == RacePhase.RACING) {
                driveBot(bot)
            } else {
                JoltVehicleInput.IDLE
            }
            if (bot.simulation.input != input) {
                bot.simulation.input = input
            }
        }

        simulation.step(simulation.fixedStepSeconds)
        advanceWheelSpin(simulation.fixedStepSeconds)
        for (bot in bots) {
            bot.simulation.step(bot.simulation.fixedStepSeconds)
        }

        rulesTick += 1L
        val result = raceSession.step(rulesTick, progressList())
        pendingRaceEvents.addAll(result.events)

        if (simulation.tick % publishEveryTicks != 0L) {
            return null
        }
        return nextSnapshot()
    }

    /** Sequence-zero snapshot published as soon as the server accepts a client. */
    fun initialSnapshot(): RenderSnapshot = nextSnapshot()

    fun currentRaceSnapshot(): RaceSnapshot = simulation.snapshot()

    /** Removes and returns race transitions accumulated since the previous drain. */
    fun drainRaceEvents(): List<RaceEvent> {
        if (pendingRaceEvents.isEmpty()) {
            return emptyList()
        }
        val events = pendingRaceEvents.toList()
        pendingRaceEvents.clear()
        return events
    }

    @Synchronized
    override fun close() {
        if (closed) {
            return
        }
        closed = true
        bots.forEach { runCatching { it.close() } }
        simulation.close()
    }

    private fun nextSnapshot(): RenderSnapshot {
        sequence += 1L
        val opponents = bots.map { bot ->
            RaceOpponentPose(bot.id, scene.carPose(bot.simulation.snapshot()))
        }
        return scene.snapshot(
            sequence = sequence,
            tick = simulation.tick,
            race = simulation.snapshot(),
            opponents = opponents,
            appliedSteer = lastAppliedInput.steer,
            wheelSpinRadians = wheelSpinRadians.toList(),
            raceHud = raceHud(),
        )
    }

    /** Snapshot-часть HUD: только наблюдаемые поля, без правил и форматирования. */
    private fun raceHud(): RenderRaceHud {
        val standings = raceSession.standings()
        val player = standings.firstOrNull { it.carId == RaceScene.CAR_ID }
        val phase = when (raceSession.phase) {
            RacePhase.COUNTDOWN -> RenderRacePhase.COUNTDOWN
            RacePhase.RACING -> RenderRacePhase.RACING
            RacePhase.FINISHED -> RenderRacePhase.FINISHED
        }
        return RenderRaceHud(
            speed = simulation.vehicle.speed.toDouble(),
            nextCheckpointId = simulation.nextCheckpoint?.id,
            lapsCompleted = simulation.lapsCompleted,
            lapCount = rulesConfig.lapCount,
            phase = phase,
            countdownRemainingTicks = raceSession.countdownRemainingTicks,
            lastLapTicks = player?.lastLapTicks,
            bestLapTicks = player?.bestLapTicks,
            playerFinished = player?.finished == true,
            position = player?.rank ?: 1,
            totalCars = standings.size.coerceAtLeast(1),
        )
    }

    private fun advanceWheelSpin(dtSeconds: Float) {
        if (!modelConfig.hasModelPaths) {
            return
        }
        val forwardSpeed = simulation.vehicle.forwardSpeed.toDouble()
        val dt = dtSeconds.toDouble()
        for (index in wheelSpinRadii.indices) {
            val radius = wheelSpinRadii[index]
            if (radius.isFinite() && radius > 0.0) {
                wheelSpinRadians[index] += forwardSpeed * dt / radius
            }
        }
    }

    private fun progressList(): List<RaceCarProgress> {
        val progress = ArrayList<RaceCarProgress>(bots.size + 1)
        progress += progressOf(RaceScene.CAR_ID, simulation.snapshot())
        for (bot in bots) {
            progress += progressOf(bot.id, bot.simulation.snapshot())
        }
        return progress
    }

    private fun progressOf(id: String, snapshot: RaceSnapshot): RaceCarProgress = RaceCarProgress(
        id = id,
        lapsCompleted = snapshot.lapsCompleted,
        nextCheckpointIndex = snapshot.nextCheckpointIndex,
        progress = snapshot.lapProgress,
    )

    private fun driveBot(bot: BotCar): JoltVehicleInput {
        val snapshot = bot.simulation.snapshot()
        val target = snapshot.nextCheckpoint ?: return JoltVehicleInput.IDLE
        val checkpoints = bot.simulation.track.orderedCheckpoints
        val next = checkpoints.getOrNull((snapshot.nextCheckpointIndex + 1) % checkpoints.size)
        val pose = scene.carPose(snapshot)
        val output = bot.driver.drive(
            DriverObservation(
                position = DriverPoint(pose.position.x, pose.position.z),
                headingRadians = pose.rotation.yaw.toFloat(),
                speed = snapshot.speed,
                target = DriverPoint(target.position.x, target.position.z),
                nextTarget = next?.let { DriverPoint(it.position.x, it.position.z) },
            ),
        )
        return JoltVehicleInput(
            throttle = output.throttle,
            // WaypointDriver is expressed in world terms: positive steer turns towards +X.
            // This Jolt wheel-controller wrapper turns the opposite way for positive input, so
            // negate only at the physics boundary instead of leaking that quirk into the driver.
            steer = -output.steer,
            brake = output.brake,
            handbrake = if (output.handbrake) 1f else 0f,
        )
    }

    private fun resetCars() {
        simulation.reset(track.startPose)
        wheelSpinRadians.fill(0.0)
        for (bot in bots) {
            bot.simulation.reset(bot.startPose)
            bot.driver.reset()
        }
        raceSession.restart()
        rulesTick = 0L
        pendingRaceEvents.clear()
        registerGrid()
    }

    /** Registers the starting grid at rules tick zero on a fresh session. */
    private fun registerGrid() {
        raceSession.step(0L, progressList())
    }

    private fun createBots(vehicleConfig: JoltVehicleConfig): List<BotCar> {
        val created = ArrayList<BotCar>(botCount)
        try {
            repeat(botCount) { index ->
                val number = index + 1
                val startPose = botStartPose(number)
                val botSimulation = RaceSimulation(track = track, vehicleConfig = vehicleConfig)
                botSimulation.vehicle.reset(startPose)
                created += BotCar(
                    id = "$BOT_ID_PREFIX$number",
                    simulation = botSimulation,
                    driver = WaypointDriver(),
                    startPose = startPose,
                )
            }
        } catch (error: Throwable) {
            created.forEach { runCatching { it.close() } }
            throw error
        }
        return created
    }

    private fun botStartPose(number: Int): PhysicsTransform3 {
        val offset = BOT_START_OFFSETS[number - 1]
        return track.startPose.copy(position = track.startPose.position + offset)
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

    private class BotCar(
        val id: String,
        val simulation: RaceSimulation,
        val driver: WaypointDriver,
        val startPose: PhysicsTransform3,
    ) : AutoCloseable {
        override fun close() {
            simulation.close()
        }
    }

    companion object {
        /** 60 Hz physics, 30 Hz snapshots. */
        const val PUBLISH_EVERY_TICKS: Long = 2L

        /** The demo race is one lap by default; bots are opt-in and off by default. */
        const val DEFAULT_LAP_COUNT: Int = 1
        const val DEFAULT_COUNTDOWN_TICKS: Long = 0L
        const val MAX_BOTS: Int = 3
        const val BOT_ID_PREFIX: String = "bot-"

        private val BOT_START_OFFSETS = listOf(
            Vec3(-4f, 0f, -4f),
            Vec3(4f, 0f, -4f),
            Vec3(-8f, 0f, -8f),
        )
    }
}
