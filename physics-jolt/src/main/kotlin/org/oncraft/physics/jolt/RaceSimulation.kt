package org.oncraft.physics.jolt

/**
 * Deterministic fixed-step race simulation: one [RaceTrack], one [JoltVehicle] and a
 * caller-driven accumulator.
 *
 * [step] advances whole 1/60 s ticks and never reads a wall clock or [kotlin.random.Random].
 * Set [input] before stepping and read [snapshot] after. Two simulations created with the same
 * track, vehicle config and input sequence produce identical chassis transforms on the same
 * Jolt native build (see `docs/PHYSICS-JOLT.md` for the platform caveats).
 */
class RaceSimulation(
    val track: RaceTrack = RaceTrack(),
    vehicleConfig: JoltVehicleConfig = JoltVehicleConfig(),
    physicsConfig: JoltPhysicsConfig = JoltPhysicsConfig(),
    val fixedStepSeconds: Float = 1f / 60f,
    val maxSubSteps: Int = 8,
) : AutoCloseable {
    init {
        require(fixedStepSeconds.isFinite() && fixedStepSeconds > 0f) {
            "Race fixed step must be finite and positive"
        }
        require(maxSubSteps >= 1) { "Race maxSubSteps must be at least 1" }
    }

    val world: JoltPhysicsWorld = JoltPhysicsWorld(
        physicsConfig.copy(fixedStepSeconds = fixedStepSeconds),
    )

    val trackInstance: RaceTrackInstance = try {
        track.build(world)
    } catch (error: Throwable) {
        world.close()
        throw error
    }

    /**
     * The car. Race collision layers are forced so that the car collides with the ground and
     * walls but not with itself; any filter in [vehicleConfig] is replaced.
     */
    val vehicle: JoltVehicle = try {
        world.createVehicle(
            config = vehicleConfig.copyWithFilter(RaceCollisionLayers.CAR_FILTER),
            transform = track.startPose,
        )
    } catch (error: Throwable) {
        world.close()
        throw error
    }

    private var accumulator = 0.0
    private var tickCount = 0L
    private var nextCheckpointIndex = 0
    private var completedLaps = 0
    private var closed = false

    /** Driver input applied to the car until replaced. */
    var input: JoltVehicleInput = JoltVehicleInput.IDLE
        set(value) {
            ensureOpen()
            field = value
            vehicle.input = value
        }

    /** Number of completed fixed steps. */
    val tick: Long
        get() = tickCount

    /** Checkpoint that must be passed next, or `null` when the track has none. */
    val nextCheckpoint: RaceCheckpoint?
        get() = track.orderedCheckpoints.getOrNull(nextCheckpointIndex)

    /** Number of fully completed checkpoint cycles. */
    val lapsCompleted: Int
        get() = completedLaps

    /** Fraction of the current lap's checkpoints already passed, in `0..1`. */
    val lapProgress: Float
        get() {
            val count = track.orderedCheckpoints.size
            return if (count == 0) 0f else nextCheckpointIndex.toFloat() / count
        }

    /**
     * Resets the car and the race bookkeeping to a fresh run: teleports the vehicle to
     * [transform] (the track start pose by default), clears its velocity, driver input and
     * controller state, discards accumulated time, zeroes the tick counter and restarts
     * checkpoint/lap progress at the first checkpoint.
     */
    fun reset(transform: PhysicsTransform3 = track.startPose) {
        ensureOpen()
        vehicle.reset(transform)
        input = JoltVehicleInput.IDLE
        accumulator = 0.0
        tickCount = 0L
        nextCheckpointIndex = 0
        completedLaps = 0
    }

    /**
     * Adds [deltaSeconds] to the accumulator and runs whole fixed steps (at most
     * [maxSubSteps]). Returns the number of steps actually executed.
     */
    fun step(deltaSeconds: Float): Int {
        ensureOpen()
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f) {
            "Delta time must be finite and non-negative"
        }
        val fixed = fixedStepSeconds.toDouble()
        accumulator += deltaSeconds.toDouble()

        var steps = 0
        while (accumulator + TIME_EPSILON >= fixed && steps < maxSubSteps) {
            world.stepFixed()
            tickCount++
            advanceCheckpoint()
            accumulator -= fixed
            steps++
        }
        if (accumulator < 0.0) {
            accumulator = 0.0
        }
        if (steps == maxSubSteps && accumulator >= fixed) {
            accumulator %= fixed
        }
        return steps
    }

    fun snapshot(): RaceSnapshot {
        ensureOpen()
        val transform = vehicle.transform
        val velocity = vehicle.linearVelocity
        val checkpoints = track.orderedCheckpoints
        return RaceSnapshot(
            tick = tickCount,
            carTransform = transform,
            carVelocity = velocity,
            speed = velocity.length(),
            forwardSpeed = velocity.dot(transform.rotation.rotate(Vec3(0f, 0f, 1f))),
            nextCheckpoint = checkpoints.getOrNull(nextCheckpointIndex),
            nextCheckpointIndex = nextCheckpointIndex,
            checkpointCount = checkpoints.size,
            lapsCompleted = completedLaps,
            lapProgress = if (checkpoints.isEmpty()) {
                0f
            } else {
                nextCheckpointIndex.toFloat() / checkpoints.size
            },
        )
    }

    /**
     * Casts a short ray straight down from the chassis centre. A hit means at least one wheel
     * (or the chassis) is close to the ground or an obstacle.
     */
    fun groundContact(maxDistance: Float = 2f): JoltRaycastHit? {
        ensureOpen()
        require(maxDistance.isFinite() && maxDistance > 0f) {
            "Ground contact distance must be finite and positive"
        }
        return world.raycast(
            origin = vehicle.transform.position,
            direction = Vec3(0f, -1f, 0f),
            maxDistance = maxDistance,
            layerMask = RaceCollisionLayers.DRIVABLE_MASK,
        )
    }

    val isGrounded: Boolean
        get() = groundContact() != null

    override fun close() {
        if (closed) {
            return
        }
        closed = true
        runCatching { vehicle.close() }
        runCatching { world.close() }
    }

    private fun advanceCheckpoint() {
        val checkpoints = track.orderedCheckpoints
        if (checkpoints.isEmpty()) {
            return
        }
        val checkpoint = checkpoints[nextCheckpointIndex]
        if (checkpoint.contains(vehicle.transform.position)) {
            nextCheckpointIndex++
            if (nextCheckpointIndex >= checkpoints.size) {
                nextCheckpointIndex = 0
                completedLaps++
            }
        }
    }

    private fun ensureOpen() {
        check(!closed) { "RaceSimulation is closed" }
    }

    private companion object {
        const val TIME_EPSILON = 1e-9
    }
}
