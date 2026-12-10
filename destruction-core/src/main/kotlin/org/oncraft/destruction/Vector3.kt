package org.oncraft.destruction

import kotlin.math.sqrt

/**
 * Small immutable 3D vector used by the pure damage model.
 *
 * The module deliberately does not depend on a physics or render vector type: destruction
 * logic must stay usable without Jolt, LWJGL or Compose. All components must be finite.
 */
data class Vector3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    init {
        require(x.isFinite() && y.isFinite() && z.isFinite()) {
            "Vector3 components must be finite"
        }
    }

    fun lengthSquared(): Float = x * x + y * y + z * z

    fun length(): Float = sqrt(lengthSquared())

    fun isZero(epsilon: Float = 1e-6f): Boolean = lengthSquared() <= epsilon * epsilon

    operator fun plus(other: Vector3): Vector3 = Vector3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vector3): Vector3 = Vector3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Float): Vector3 = Vector3(x * scale, y * scale, z * scale)

    operator fun unaryMinus(): Vector3 = Vector3(-x, -y, -z)

    fun dot(other: Vector3): Float = x * other.x + y * other.y + z * other.z

    /** Returns a unit vector, or `null` when this vector is (numerically) zero. */
    fun normalizedOrNull(epsilon: Float = 1e-6f): Vector3? {
        val length = length()
        if (length <= epsilon) return null
        return this * (1f / length)
    }

    /** Clamps the vector length to [maxLength] without changing its direction. */
    fun limited(maxLength: Float): Vector3 {
        require(maxLength.isFinite() && maxLength >= 0f) {
            "Maximum length must be finite and non-negative"
        }
        val length = length()
        if (length <= maxLength || length <= 1e-6f) return this
        return this * (maxLength / length)
    }

    companion object {
        val ZERO = Vector3(0f, 0f, 0f)
        val UNIT_X = Vector3(1f, 0f, 0f)
        val UNIT_Y = Vector3(0f, 1f, 0f)
        val UNIT_Z = Vector3(0f, 0f, 1f)
    }
}
