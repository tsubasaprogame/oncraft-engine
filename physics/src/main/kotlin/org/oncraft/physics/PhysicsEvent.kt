package org.oncraft.physics

data class Impact(
    val stepIndex: Long,
    val firstEntityId: String,
    val secondEntityId: String,
    val position: Vec2,
    val normal: Vec2,
    val normalImpulse: Float,
    val tangentImpulse: Float,
) {
    init {
        require(firstEntityId < secondEntityId) { "Impact entities must use canonical order" }
        require(normalImpulse.isFinite() && normalImpulse >= 0f) {
            "Impact normal impulse must be finite and non-negative"
        }
        require(tangentImpulse.isFinite()) { "Impact tangent impulse must be finite" }
    }
}
