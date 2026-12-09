package org.oncraft.physics.jolt

/**
 * Layer/mask collision filter, matching the familiar 32-bit category/mask model.
 *
 * Two bodies collide only when each body's mask contains the other body's layer. All bodies
 * with the same `(layer, mask)` pair share one Jolt object layer internally; the world supports
 * at most [JoltPhysicsConfig.maxCollisionFilterSlots] distinct pairs.
 */
data class CollisionFilter3(
    val layer: Int = 0,
    val mask: Int = ALL_LAYERS,
) {
    init {
        require(layer in 0..31) { "Collision layer must be in 0..31" }
    }

    fun collidesWith(other: CollisionFilter3): Boolean =
        (mask and (1 shl other.layer)) != 0 && (other.mask and (1 shl layer)) != 0

    companion object {
        const val ALL_LAYERS: Int = -1
    }
}
