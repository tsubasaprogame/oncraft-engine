package org.oncraft.physics

data class Transform(
    val x: Float = 0f,
    val y: Float = 0f,
    val angle: Float = 0f,
) {
    init {
        require(x.isFinite() && y.isFinite() && angle.isFinite()) {
            "Transform components must be finite"
        }
    }
}
