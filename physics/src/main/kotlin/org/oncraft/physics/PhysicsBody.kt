package org.oncraft.physics

class PhysicsBody(
    val entityId: String,
    val shape: PhysicsShape,
    x: Float = 0f,
    y: Float = 0f,
    angle: Float = 0f,
    val type: BodyType = BodyType.DYNAMIC,
    val material: PhysicsMaterial = PhysicsMaterial(),
    val filter: CollisionFilter = CollisionFilter(),
    val motionMode: MotionMode = MotionMode.DISCRETE,
    val linearDamping: Float = 0f,
    val angularDamping: Float = 0f,
) {
    constructor(definition: BodyDef) : this(
        entityId = definition.entityId,
        shape = definition.shape,
        x = definition.transform.x,
        y = definition.transform.y,
        angle = definition.transform.angle,
        type = definition.type,
        material = definition.material,
        filter = definition.filter,
        motionMode = definition.motionMode,
        linearDamping = definition.linearDamping,
        angularDamping = definition.angularDamping,
    )

    var x: Float = x
        private set
    var y: Float = y
        private set
    var angle: Float = angle
        private set

    val transform: Transform
        get() = Transform(x, y, angle)

    val mass: Float
    val inertia: Float
    val inverseMass: Float
    val inverseInertia: Float

    private var cachedAabb: Aabb

    val aabb: Aabb
        get() = cachedAabb

    init {
        require(entityId.isNotBlank()) { "Physics entity ID must not be blank" }
        require(linearDamping.isFinite() && linearDamping >= 0f) {
            "Linear damping must be finite and non-negative"
        }
        require(angularDamping.isFinite() && angularDamping >= 0f) {
            "Angular damping must be finite and non-negative"
        }
        requireFinitePose(x, y, angle)
        if (type == BodyType.DYNAMIC) {
            val properties = PhysicsMath.massProperties(shape, material.density)
            val calculatedInverseMass = 1f / properties.mass
            val calculatedInverseInertia = 1f / properties.inertia
            require(calculatedInverseMass.isFinite()) { "Dynamic body inverse mass must be finite" }
            require(calculatedInverseInertia.isFinite()) { "Dynamic body inverse inertia must be finite" }
            mass = properties.mass
            inertia = properties.inertia
            inverseMass = calculatedInverseMass
            inverseInertia = calculatedInverseInertia
        } else {
            mass = 0f
            inertia = 0f
            inverseMass = 0f
            inverseInertia = 0f
        }
        cachedAabb = PhysicsMath.worldAabb(shape, x, y, angle)
    }

    fun setPosition(x: Float, y: Float) {
        setPose(x, y, angle)
    }

    fun setPose(x: Float, y: Float, angle: Float) {
        requireFinitePose(x, y, angle)
        this.x = x
        this.y = y
        this.angle = angle
        cachedAabb = PhysicsMath.worldAabb(shape, x, y, angle)
    }

    private fun requireFinitePose(x: Float, y: Float, angle: Float) {
        require(x.isFinite() && y.isFinite() && angle.isFinite()) {
            "Body pose must be finite"
        }
    }
}
