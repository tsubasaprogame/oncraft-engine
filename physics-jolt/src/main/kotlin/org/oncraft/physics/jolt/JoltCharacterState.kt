package org.oncraft.physics.jolt

/** Read-only state of a virtual character after a simulation tick. */
data class JoltCharacterState(
    val transform: PhysicsTransform3,
    val linearVelocity: Vec3,
    /** True when a walkable surface is directly below the capsule. */
    val supported: Boolean,
    /** Surface normal of the ground probe hit, or null when unsupported. */
    val groundNormal: Vec3?,
)
