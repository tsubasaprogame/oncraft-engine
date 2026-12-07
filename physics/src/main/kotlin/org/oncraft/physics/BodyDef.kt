package org.oncraft.physics

data class BodyDef(
    val entityId: String,
    val shape: PhysicsShape,
    val type: BodyType = BodyType.DYNAMIC,
    val transform: Transform = Transform(),
    val material: PhysicsMaterial = PhysicsMaterial(),
    val filter: CollisionFilter = CollisionFilter(),
    val motionMode: MotionMode = MotionMode.DISCRETE,
    val linearDamping: Float = 0f,
    val angularDamping: Float = 0f,
) {
    init {
        require(entityId.isNotBlank()) { "Physics entity ID must not be blank" }
        require(linearDamping.isFinite() && linearDamping >= 0f) {
            "Linear damping must be finite and non-negative"
        }
        require(angularDamping.isFinite() && angularDamping >= 0f) {
            "Angular damping must be finite and non-negative"
        }
    }
}
