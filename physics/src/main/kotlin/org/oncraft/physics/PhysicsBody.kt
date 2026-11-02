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

    var linearVelocity: Vec2 = Vec2(0f, 0f)
        private set
    var angularVelocity: Float = 0f
        private set

    private var accumulatedForceX = 0f
    private var accumulatedForceY = 0f
    private var accumulatedTorque = 0f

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

    internal fun addForce(force: Vec2, worldPoint: Vec2?) {
        if (type != BodyType.DYNAMIC) return
        accumulatedForceX += force.x
        accumulatedForceY += force.y
        if (worldPoint != null) {
            accumulatedTorque += (worldPoint.x - x) * force.y - (worldPoint.y - y) * force.x
        }
    }

    internal fun addImpulse(impulse: Vec2, worldPoint: Vec2?) {
        if (type != BodyType.DYNAMIC) return
        linearVelocity = Vec2(
            linearVelocity.x + impulse.x * inverseMass,
            linearVelocity.y + impulse.y * inverseMass,
        )
        if (worldPoint != null) {
            val torque = (worldPoint.x - x) * impulse.y - (worldPoint.y - y) * impulse.x
            angularVelocity += torque * inverseInertia
        }
    }

    internal fun integrate(dt: Float) {
        if (type != BodyType.DYNAMIC) return
        val linearScale = 1f / (1f + linearDamping * dt)
        val angularScale = 1f / (1f + angularDamping * dt)
        linearVelocity = Vec2(
            (linearVelocity.x + accumulatedForceX * inverseMass * dt) * linearScale,
            (linearVelocity.y + accumulatedForceY * inverseMass * dt) * linearScale,
        )
        angularVelocity = (angularVelocity + accumulatedTorque * inverseInertia * dt) * angularScale
        setPose(
            x + linearVelocity.x * dt,
            y + linearVelocity.y * dt,
            angle + angularVelocity * dt,
        )
    }

    internal fun clearForces() {
        accumulatedForceX = 0f
        accumulatedForceY = 0f
        accumulatedTorque = 0f
    }

    internal fun setVelocities(linear: Vec2, angular: Float) {
        require(angular.isFinite()) { "Angular velocity must be finite" }
        linearVelocity = linear
        angularVelocity = angular
    }

    internal fun setKinematicVelocity(linear: Vec2, angular: Float) {
        linearVelocity = linear
        angularVelocity = angular
    }

    private fun requireFinitePose(x: Float, y: Float, angle: Float) {
        require(x.isFinite() && y.isFinite() && angle.isFinite()) {
            "Body pose must be finite"
        }
    }
}
