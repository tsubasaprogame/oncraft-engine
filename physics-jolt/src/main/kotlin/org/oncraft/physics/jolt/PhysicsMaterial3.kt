package org.oncraft.physics.jolt

/** Surface properties applied to a body. */
data class PhysicsMaterial3(
    val friction: Float = 0.5f,
    val restitution: Float = 0f,
) {
    init {
        require(friction.isFinite() && friction >= 0f) {
            "Friction must be finite and non-negative"
        }
        require(restitution.isFinite() && restitution in 0f..1f) {
            "Restitution must be finite and in 0..1"
        }
    }
}
