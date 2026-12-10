package org.oncraft.physics.jolt

/**
 * Stable handle for a constraint owned by a [JoltPhysicsWorld].
 *
 * Like [BodyId], the generation is bumped when the slot is recycled, so a stale handle can never
 * operate on a newly created constraint.
 */
data class ConstraintId(
    val index: Int,
    val generation: Int,
) {
    init {
        require(index >= 0) { "ConstraintId index must be non-negative" }
        require(generation >= 0) { "ConstraintId generation must be non-negative" }
    }
}
