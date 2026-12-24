package org.oncraft.ironyard.demo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Trig and matrix helpers matching the original script's conventions. */
object IronYardMath {
    const val PI: Double = kotlin.math.PI
    const val DEG: Double = 180.0 / PI

    fun wrap(a: Double): Double = atan2(sin(a), cos(a))
    fun clip(v: Double, l: Double, h: Double): Double = min(h, max(v, l))
    fun mix(a: Double, b: Double, k: Double): Double = a + (b - a) * k
    fun sig(v: Int): Double = if (v < 0) -1.0 else if (v > 0) 1.0 else 0.0
    fun hyp(a: Double, b: Double): Double = hypot(a, b)

    /** Row-major 3x3 multiply. */
    fun mul(a: DoubleArray, b: DoubleArray): DoubleArray {
        val r = DoubleArray(9)
        for (i in 0 until 3) for (j in 0 until 3) {
            r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j]
        }
        return r
    }

    fun app(q: DoubleArray, v: DoubleArray): DoubleArray = doubleArrayOf(
        q[0] * v[0] + q[1] * v[1] + q[2] * v[2],
        q[3] * v[0] + q[4] * v[1] + q[5] * v[2],
        q[6] * v[0] + q[7] * v[1] + q[8] * v[2],
    )

    fun app(q: DoubleArray, x: Double, y: Double, z: Double): DoubleArray = doubleArrayOf(
        q[0] * x + q[1] * y + q[2] * z,
        q[3] * x + q[4] * y + q[5] * z,
        q[6] * x + q[7] * y + q[8] * z,
    )

    fun eul(rx: Double, ry: Double, rz: Double): DoubleArray {
        val x = rx / DEG
        val y = ry / DEG
        val z = rz / DEG
        val a = cos(x)
        val b = sin(x)
        val c = cos(y)
        val d = sin(y)
        val e = cos(z)
        val f = sin(z)
        return doubleArrayOf(
            c * e, -c * f, d,
            a * f + b * e * d, a * e - b * f * d, -b * c,
            b * f - a * e * d, b * e + a * f * d, a * c,
        )
    }

    /** Returns (x, y, z) Euler degrees. */
    fun toE(m: DoubleArray): DoubleArray {
        val y = asin(clip(m[2], -1.0, 1.0)) * DEG
        return if (abs(m[2]) < 0.9999) {
            doubleArrayOf(atan2(-m[5], m[8]) * DEG, y, atan2(-m[1], m[0]) * DEG)
        } else {
            doubleArrayOf(atan2(m[7], m[4]) * DEG, y, 0.0)
        }
    }

    fun rotM(x: Double, y: Double, z: Double, t: Double): DoubleArray {
        val c = cos(t)
        val s = sin(t)
        val k = 1.0 - c
        return doubleArrayOf(
            c + x * x * k, x * y * k - z * s, x * z * k + y * s,
            y * x * k + z * s, c + y * y * k, y * z * k - x * s,
            z * x * k - y * s, z * y * k + x * s, c + z * z * k,
        )
    }

    fun hyp3(x: Double, y: Double, z: Double): Double = hypot(x, hypot(y, z))

    fun ortho(q: DoubleArray): DoubleArray {
        var ax = q[0]
        var ay = q[3]
        var az = q[6]
        var l = hyp3(ax, ay, az).let { if (it == 0.0) 1.0 else it }
        ax /= l; ay /= l; az /= l
        var bx = q[1]
        var by = q[4]
        var bz = q[7]
        val d = ax * bx + ay * by + az * bz
        bx -= d * ax; by -= d * ay; bz -= d * az
        l = hyp3(bx, by, bz).let { if (it == 0.0) 1.0 else it }
        bx /= l; by /= l; bz /= l
        return doubleArrayOf(
            ax, bx, ay * bz - az * by,
            ay, by, az * bx - ax * bz,
            az, bz, ax * by - ay * bx,
        )
    }
}
