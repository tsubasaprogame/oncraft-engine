package org.oncraft.physics

data class ContactPoint(
    val position: Vec2,
    val penetration: Float,
) {
    init {
        require(penetration.isFinite() && penetration >= 0f) {
            "Contact penetration must be finite and non-negative"
        }
    }
}
