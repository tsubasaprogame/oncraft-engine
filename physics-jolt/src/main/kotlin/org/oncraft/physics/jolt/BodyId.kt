package org.oncraft.physics.jolt

/**
 * Stable handle for a body in a [JoltPhysicsWorld]. The generation is bumped every time the
 * underlying slot is recycled, so a handle from a destroyed body can never operate on a new body.
 */
data class BodyId(
    val index: Int,
    val generation: Int,
) {
    init {
        require(index >= 0) { "BodyId index must be non-negative" }
        require(generation >= 0) { "BodyId generation must be non-negative" }
    }
}
