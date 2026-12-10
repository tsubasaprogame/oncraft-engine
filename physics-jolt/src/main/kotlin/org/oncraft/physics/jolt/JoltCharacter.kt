package org.oncraft.physics.jolt

/**
 * Convenience wrapper around a virtual character slot.
 *
 * The wrapper does not own the native object; [JoltPhysicsWorld.destroyCharacter]
 * releases it. All calls are single-threaded and delegate to the owning world.
 */
class JoltCharacter internal constructor(
    val id: CharacterId,
    private val world: JoltPhysicsWorld,
) {
    val state: JoltCharacterState get() = world.characterState(id)

    val transform: PhysicsTransform3 get() = state.transform

    val linearVelocity: Vec3 get() = state.linearVelocity

    val isSupported: Boolean get() = state.supported

    fun setLinearVelocity(velocity: Vec3) {
        world.setCharacterLinearVelocity(id, velocity)
    }

    /** Adds world gravity to the velocity for one fixed step (call before [move]). */
    fun applyGravity(deltaSeconds: Float) {
        world.applyCharacterGravity(id, deltaSeconds)
    }

    /** Advances the character by one fixed step using the current velocity. */
    fun move(deltaSeconds: Float) {
        world.moveCharacter(id, deltaSeconds)
    }

    fun teleport(transform: PhysicsTransform3) {
        world.teleportCharacter(id, transform)
    }
}
