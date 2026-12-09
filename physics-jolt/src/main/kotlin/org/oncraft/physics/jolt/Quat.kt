package org.oncraft.physics.jolt

/**
 * A finite, non-zero quaternion in Jolt's (x, y, z, w) layout. The constructor does not
 * normalise; [normalized] returns a unit quaternion before it is handed to Jolt.
 */
data class Quat(
    val x: Float,
    val y: Float,
    val z: Float,
    val w: Float,
) {
    init {
        require(x.isFinite() && y.isFinite() && z.isFinite() && w.isFinite()) {
            "Quat components must be finite"
        }
        require(lengthSquared() > 1e-12f) {
            "Quat must not be zero"
        }
    }

    fun lengthSquared(): Float = x * x + y * y + z * z + w * w

    fun length(): Float = kotlin.math.sqrt(lengthSquared())

    fun normalized(): Quat {
        val length = length()
        require(length > 1e-6f) { "Cannot normalize a zero Quat" }
        return Quat(x / length, y / length, z / length, w / length)
    }

    /** Rotates [vector] by this (unit) quaternion. */
    fun rotate(vector: Vec3): Vec3 {
        val unit = normalized()
        val axis = Vec3(unit.x, unit.y, unit.z)
        val twiceCross = axis.cross(vector) * 2f
        return vector + twiceCross * unit.w + axis.cross(twiceCross)
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)
    }
}
