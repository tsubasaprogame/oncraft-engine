package org.oncraft.animation

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A finite, non-zero quaternion in `(x, y, z, w)` layout. The constructor does not normalise;
 * [normalized] is applied where unit rotations are required.
 */
data class Quat(
    val x: Float,
    val y: Float,
    val z: Float,
    val w: Float,
) {
    init {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite() || !w.isFinite()) {
            throw AnimationException("Quat components must be finite, got ($x, $y, $z, $w)")
        }
        if (lengthSquared() <= 1e-12f) {
            throw AnimationException("Quat must not be zero")
        }
    }

    fun lengthSquared(): Float = x * x + y * y + z * z + w * w

    fun length(): Float = sqrt(lengthSquared())

    fun dot(other: Quat): Float = x * other.x + y * other.y + z * other.z + w * other.w

    fun normalized(): Quat {
        val length = length()
        if (length <= 1e-6f) {
            throw AnimationException("Cannot normalize a zero Quat")
        }
        return Quat(x / length, y / length, z / length, w / length)
    }

    /** Hamilton product, parent rotation * child rotation. */
    operator fun times(other: Quat): Quat = Quat(
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w,
        w * other.w - x * other.x - y * other.y - z * other.z,
    )

    operator fun unaryMinus(): Quat = Quat(-x, -y, -z, -w)

    /** Rotates [vector] by this (unit) quaternion. */
    fun rotate(vector: Vec3): Vec3 {
        val unit = normalized()
        val axis = Vec3(unit.x, unit.y, unit.z)
        val twiceCross = axis.cross(vector) * 2f
        return vector + twiceCross * unit.w + axis.cross(twiceCross)
    }

    /**
     * Spherical interpolation along the shortest arc. Negating either endpoint selects the
     * equivalent rotation with a non-negative dot product, so `q.slerp(-q, t)` stays at `q`.
     */
    fun slerp(target: Quat, alpha: Float): Quat {
        if (!alpha.isFinite()) {
            throw AnimationException("Quat slerp alpha must be finite, got $alpha")
        }
        if (alpha <= 0f) return this
        if (alpha >= 1f) return target

        val from = normalized()
        var to = target.normalized()
        var cosine = from.dot(to)
        if (cosine < 0f) {
            cosine = -cosine
            to = -to
        }

        // Near-parallel quaternions: linear interpolation avoids a division by a tiny sine.
        if (cosine > 0.9995f) {
            return Quat(
                from.x + (to.x - from.x) * alpha,
                from.y + (to.y - from.y) * alpha,
                from.z + (to.z - from.z) * alpha,
                from.w + (to.w - from.w) * alpha,
            ).normalized()
        }

        val omega = acos(cosine.coerceIn(-1f, 1f))
        val sine = sin(omega)
        if (abs(sine) <= 1e-6f) return from
        val fromScale = sin((1f - alpha) * omega) / sine
        val toScale = sin(alpha * omega) / sine
        return Quat(
            from.x * fromScale + to.x * toScale,
            from.y * fromScale + to.y * toScale,
            from.z * fromScale + to.z * toScale,
            from.w * fromScale + to.w * toScale,
        ).normalized()
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        /** Builds a unit quaternion from [axis] and a right-handed rotation in radians. */
        fun fromAxisAngle(axis: Vec3, radians: Float): Quat {
            if (!radians.isFinite()) {
                throw AnimationException("Rotation angle must be finite, got $radians")
            }
            val unitAxis = axis.normalized()
            val half = radians * 0.5f
            val sine = sin(half)
            return Quat(
                unitAxis.x * sine,
                unitAxis.y * sine,
                unitAxis.z * sine,
                cos(half),
            )
        }
    }
}
