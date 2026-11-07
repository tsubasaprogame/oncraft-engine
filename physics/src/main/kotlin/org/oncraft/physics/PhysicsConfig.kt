package org.oncraft.physics

data class PhysicsConfig(
    val fixedDt: Float = 1f / 60f,
) {
    init {
        require(fixedDt.isFinite() && fixedDt > 0f) {
            "Fixed dt must be finite and positive"
        }
    }
}
