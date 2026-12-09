package org.oncraft.animation

import kotlin.math.sqrt

/**
 * A finite 3D vector in metres. The animation core keeps its own value type so it does not depend
 * on physics or render modules.
 */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    init {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) {
            throw AnimationException("Vec3 components must be finite, got ($x, $y, $z)")
        }
    }

    fun lengthSquared(): Float = x * x + y * y + z * z

    fun length(): Float = sqrt(lengthSquared())

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    fun normalized(): Vec3 {
        val length = length()
        if (length <= 1e-6f) {
            throw AnimationException("Cannot normalize a zero Vec3")
        }
        return div(length)
    }

    /** Linear interpolation from this vector to [other] at [alpha] in 0..1. */
    fun lerp(other: Vec3, alpha: Float): Vec3 = Vec3(
        x + (other.x - x) * alpha,
        y + (other.y - y) * alpha,
        z + (other.z - z) * alpha,
    )

    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Float): Vec3 = Vec3(x * scale, y * scale, z * scale)

    operator fun div(scale: Float): Vec3 {
        if (scale == 0f) {
            throw AnimationException("Cannot divide a Vec3 by zero")
        }
        return Vec3(x / scale, y / scale, z / scale)
    }

    operator fun unaryMinus(): Vec3 = Vec3(-x, -y, -z)

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val UNIT_X = Vec3(1f, 0f, 0f)
        val UNIT_Y = Vec3(0f, 1f, 0f)
        val UNIT_Z = Vec3(0f, 0f, 1f)
    }
}
