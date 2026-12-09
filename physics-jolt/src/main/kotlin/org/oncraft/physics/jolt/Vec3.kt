package org.oncraft.physics.jolt

/**
 * A finite 3D vector in metres. The module deliberately keeps a small value type instead of
 * exposing Jolt JNI vectors, so callers never have to manage native wrappers for plain math.
 */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    init {
        require(x.isFinite() && y.isFinite() && z.isFinite()) {
            "Vec3 components must be finite"
        }
    }

    fun lengthSquared(): Float = x * x + y * y + z * z

    fun length(): Float = kotlin.math.sqrt(lengthSquared())

    fun isZero(epsilon: Float = 1e-6f): Boolean = lengthSquared() <= epsilon * epsilon

    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Float): Vec3 = Vec3(x * scale, y * scale, z * scale)

    operator fun div(scale: Float): Vec3 {
        require(scale != 0f) { "Cannot divide a Vec3 by zero" }
        return Vec3(x / scale, y / scale, z / scale)
    }

    operator fun unaryMinus(): Vec3 = Vec3(-x, -y, -z)

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    fun normalized(): Vec3 {
        val length = length()
        require(length > 1e-6f) { "Cannot normalize a zero Vec3" }
        return div(length)
    }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UNIT_Y = Vec3(0f, 1f, 0f)
    }
}
