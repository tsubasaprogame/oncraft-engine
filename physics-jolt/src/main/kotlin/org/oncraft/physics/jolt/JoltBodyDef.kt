package org.oncraft.physics.jolt

/** Description of a body to create in a [JoltPhysicsWorld]. */
data class JoltBodyDef(
    val shape: JoltShape,
    val type: JoltBodyType = JoltBodyType.DYNAMIC,
    val transform: PhysicsTransform3 = PhysicsTransform3.IDENTITY,
    val material: PhysicsMaterial3 = PhysicsMaterial3(),
    val filter: CollisionFilter3 = CollisionFilter3(),
    val ccd: Boolean = false,
    val linearDamping: Float = 0f,
    val angularDamping: Float = 0f,
    val allowSleeping: Boolean = true,
    /**
     * Optional mass in kilograms. Jolt normally derives mass from the shape density; when this
     * is set the shape's inertia tensor is scaled to the requested mass.
     */
    val mass: Float? = null,
) {
    init {
        require(linearDamping.isFinite() && linearDamping >= 0f) {
            "Linear damping must be finite and non-negative"
        }
        require(angularDamping.isFinite() && angularDamping >= 0f) {
            "Angular damping must be finite and non-negative"
        }
        require(!ccd || type == JoltBodyType.DYNAMIC) {
            "Continuous collision detection is only meaningful for dynamic bodies"
        }
        require(mass == null || (mass.isFinite() && mass > 0f)) {
            "Body mass must be finite and positive when specified"
        }
    }
}
