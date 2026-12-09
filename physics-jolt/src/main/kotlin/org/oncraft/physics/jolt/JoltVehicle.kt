package org.oncraft.physics.jolt

/**
 * A wheeled vehicle living in a [JoltPhysicsWorld].
 *
 * The vehicle is advanced by the world's fixed steps; there is no separate clock or update
 * loop. Call [setInput]/[input] before stepping, then read [transform], [linearVelocity] and
 * [speed]. [close] detaches the native constraint and destroys the chassis body; it is
 * idempotent. Using a closed vehicle throws [IllegalStateException].
 */
class JoltVehicle internal constructor(
    private val world: JoltPhysicsWorld,
    val id: VehicleId,
    val config: JoltVehicleConfig,
    /** Handle of this vehicle's dynamic chassis body. */
    val chassis: BodyId,
) : AutoCloseable {
    private var closed = false

    val isClosed: Boolean
        get() = closed

    /** Driver input for the next fixed step(s). */
    var input: JoltVehicleInput
        get() {
            ensureOpen()
            return world.vehicleInput(id)
        }
        set(value) {
            ensureOpen()
            world.setVehicleInput(id, value)
        }

    val transform: PhysicsTransform3
        get() {
            ensureOpen()
            return world.vehicleTransform(id)
        }

    val linearVelocity: Vec3
        get() {
            ensureOpen()
            return world.vehicleLinearVelocity(id)
        }

    val angularVelocity: Vec3
        get() {
            ensureOpen()
            return world.vehicleAngularVelocity(id)
        }

    /** Magnitude of the chassis linear velocity in metres per second. */
    val speed: Float
        get() = linearVelocity.length()

    /** Chassis forward direction (local +Z) in world space. */
    val forward: Vec3
        get() = transform.rotation.rotate(FORWARD)

    /** Signed speed along [forward]: positive when driving forward, negative in reverse. */
    val forwardSpeed: Float
        get() = linearVelocity.dot(forward)

    /**
     * Teleports the vehicle to [transform] and clears velocity, driver input, gear and engine
     * RPM. The next fixed step resumes from rest at the new pose.
     */
    fun reset(transform: PhysicsTransform3) {
        ensureOpen()
        world.resetVehicle(id, transform)
    }

    /** Called by the world when the vehicle is destroyed. */
    internal fun markClosed() {
        closed = true
    }

    override fun close() {
        if (closed) {
            return
        }
        closed = true
        if (!world.isClosed) {
            world.destroyVehicle(id)
        }
    }

    private fun ensureOpen() {
        check(!closed) { "JoltVehicle is closed" }
    }

    private companion object {
        val FORWARD = Vec3(0f, 0f, 1f)
    }
}
