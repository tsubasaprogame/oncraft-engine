package org.oncraft.physics

class PhysicsBody(
    val entityId: String,
    val shape: PhysicsShape,
    x: Float = 0f,
    y: Float = 0f,
    angle: Float = 0f,
) {
    var x: Float = x
        private set
    var y: Float = y
        private set
    var angle: Float = angle
        private set

    private var cachedAabb: Aabb

    val aabb: Aabb
        get() = cachedAabb

    init {
        requireFinitePose(x, y, angle)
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
