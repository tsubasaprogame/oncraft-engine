package org.oncraft.physics

data class PhysicsMaterial(
    val density: Float = 1f,
    val friction: Float = 0.5f,
    val restitution: Float = 0f,
) {
    init {
        require(density.isFinite() && density > 0f) {
            "Material density must be finite and positive"
        }
        require(friction.isFinite() && friction >= 0f) {
            "Material friction must be finite and non-negative"
        }
        require(restitution.isFinite() && restitution >= 0f && restitution <= 1f) {
            "Material restitution must be finite and between zero and one"
        }
    }
}
