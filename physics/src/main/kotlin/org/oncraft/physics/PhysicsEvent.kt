package org.oncraft.physics

sealed interface PhysicsEvent {
    val stepIndex: Long
}

data class Impact(
    override val stepIndex: Long,
    val firstEntityId: String,
    val secondEntityId: String,
    val position: Vec2,
    val normal: Vec2,
    val normalImpulse: Float,
    val tangentImpulse: Float,
) : PhysicsEvent {
    init {
        require(firstEntityId < secondEntityId) { "Impact entities must use canonical order" }
        require(normalImpulse.isFinite() && normalImpulse >= 0f) {
            "Impact normal impulse must be finite and non-negative"
        }
        require(tangentImpulse.isFinite()) { "Impact tangent impulse must be finite" }
    }
}

data class BodyDestroyed(
    override val stepIndex: Long,
    val entityId: String,
) : PhysicsEvent

data class FragmentSpawned(
    override val stepIndex: Long,
    val entityId: String,
) : PhysicsEvent
