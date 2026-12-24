package org.oncraft.ironyard.demo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural tuning-parts builder: direct port of `build(c, kind, n)` from the
 * original IRON YARD script (kinds 1..11, levels 0..9).
 */
object IronYardBuild {
    class MeshSpec(val vertices: FloatArray, val indices: IntArray)

    class BuiltPart(
        val key: String,
        val x: Double,
        val y: Double,
        val z: Double,
        val meshes: LinkedHashMap<String, MeshSpec>,
    )

    private val ml = PI / 180.0
    private val trimNames = listOf(
        "RS / Alloy", "RS / Signal", "RS / Ivory", "RS / Bronze", "RS / Graphite",
        "RS / Signal", "RS / Bronze", "RS / Ivory", "RS / Alloy", "RS / Signal",
    )
    private const val BLACK = "RS / Graphite"
    private const val CHROME = "RS / Alloy"
    private const val DARK = "RS / Intake"
    private const val RED = "LED / Brake"
    private const val ORANGE = "RS / Amber"
    private const val ICE = "RS / Ice"

    fun build(carIndex: Int, w: Double, l: Double, r: Double, dims: IntArray, kind: Int, n: Int): List<BuiltPart> {
        val W = w
        val L = l
        val R = r
        val B = dims[0].toDouble()
        val H = dims[1].toDouble()
        val F = dims[2].toDouble()
        val truck = carIndex == 2 || carIndex == 6
        val short = carIndex == 3 || carIndex == 4 || carIndex == 8
        val trim = trimNames[n]
        val out = ArrayList<BuiltPart>()
        var cur: BuiltPart? = null
        val currentParts = LinkedHashMap<String, BuiltPart>()

        fun start(key: String, x: Double, y: Double, z: Double) {
            val existing = currentParts[key]
            if (existing != null && existing.x == x && existing.y == y && existing.z == z) {
                cur = existing
            } else {
                val part = BuiltPart(key, x, y, z, LinkedHashMap())
                out += part
                cur = part
                currentParts[key] = part
            }
        }

        // Simpler mutable mesh registry per part.
        val builders = HashMap<BuiltPart, HashMap<String, MutableMesh>>()
        fun bm(m: String): MutableMesh {
            val part = cur ?: error("no active part")
            return builders.getOrPut(part) { LinkedHashMap() }.getOrPut(m) { MutableMesh() }
        }

        fun poly(m: String, pts: List<DoubleArray>, faces: List<IntArray>) {
            val target = bm(m)
            for (f in faces) {
                val q = target.vertices.size / 3
                for (a in f) {
                    val p = pts[a]
                    target.vertices += p[0].toFloat()
                    target.vertices += p[1].toFloat()
                    target.vertices += p[2].toFloat()
                }
                var j = 2
                while (j < f.size) {
                    target.indices += q
                    target.indices += q + j - 1
                    target.indices += q + j
                    j++
                }
            }
        }

        fun boxPart(m: String, x: Double, y: Double, z: Double, ww: Double, hh: Double, dd: Double, angle: Double = 0.0) {
            val v = ArrayList<DoubleArray>(8)
            val ca = cos(angle)
            val sa = sin(angle)
            for (a in doubleArrayOf(-1.0, 1.0)) {
                for (pair in arrayOf(doubleArrayOf(-1.0, -1.0), doubleArrayOf(1.0, -1.0), doubleArrayOf(1.0, 1.0), doubleArrayOf(-1.0, 1.0))) {
                    val bb = pair[0]
                    val e = pair[1]
                    v += doubleArrayOf(
                        x + (bb * ww * ca - e * hh * sa) / 2,
                        y + (e * hh * ca + bb * ww * sa) / 2,
                        z + a * dd / 2,
                    )
                }
            }
            val faces = arrayOf(
                intArrayOf(0, 3, 2, 1), intArrayOf(4, 5, 6, 7),
                intArrayOf(0, 1, 5, 4), intArrayOf(1, 2, 6, 5),
                intArrayOf(2, 3, 7, 6), intArrayOf(3, 0, 4, 7),
            )
            for (face in faces) {
                val a = face[0]
                val b = face[1]
                val c0 = face[2]
                val d0 = face[3]
                val nSeg = max(1.0, ceil(dist(v[a], v[b]) / 7.0)).toInt()
                val mSeg = max(1.0, ceil(dist(v[a], v[d0]) / 7.0)).toInt()
                fun at(i: Int, j: Int): DoubleArray {
                    val p = v[a]
                    val pb = v[b]
                    val pd = v[d0]
                    return doubleArrayOf(
                        p[0] + (pb[0] - p[0]) * i / nSeg + (pd[0] - p[0]) * j / mSeg,
                        p[1] + (pb[1] - p[1]) * i / nSeg + (pd[1] - p[1]) * j / mSeg,
                        p[2] + (pb[2] - p[2]) * i / nSeg + (pd[2] - p[2]) * j / mSeg,
                    )
                }
                for (i in 0 until nSeg) {
                    for (j in 0 until mSeg) {
                        poly(
                            m,
                            listOf(at(i, j), at(i + 1, j), at(i + 1, j + 1), at(i, j + 1)),
                            listOf(intArrayOf(0, 1, 2, 3)),
                        )
                    }
                }
            }
        }

        fun ringPart(m: String, x: Double, y: Double, z: Double, radius: Double, t: Double, d: Double, axis: Double = 0.0) {
            val pts = ArrayList<DoubleArray>(96)
            val faces = ArrayList<IntArray>(96)
            for (i in 0 until 24) {
                val a = i * PI / 12.0
                val ca = cos(a)
                val sa = sin(a)
                for (pair in arrayOf(doubleArrayOf(radius, -d / 2), doubleArrayOf(radius, d / 2), doubleArrayOf(max(0.001, t), d / 2), doubleArrayOf(max(0.001, t), -d / 2))) {
                    val rad = pair[0]
                    val h = pair[1]
                    val u = rad * ca
                    val vv = rad * sa
                    pts += if (axis != 0.0) {
                        doubleArrayOf(x + axis * h, y + u, z + vv * axis)
                    } else {
                        doubleArrayOf(x + u, y + vv, z + h)
                    }
                }
                for (k in 0 until 4) {
                    val j = (k + 1) % 4
                    val q = 4 * i
                    val b = 4 * ((i + 1) % 24)
                    faces += intArrayOf(q + k, b + k, b + j, q + j)
                }
            }
            poly(m, pts, faces)
        }

        when (kind) {
            1, 2 -> {
                val s = if (kind == 1) 1.0 else -1.0
                val h = 7.0 + (n % 3) * 1.6
                val ww = W - 2 + (n % 4)
                start(if (s > 0) "ram" else "tail", 0.0, R + 1.0, s * (L + 3.0))
                boxPart(BLACK, 0.0, 0.0, 0.0, ww * 2.0, h, 9.0)
                boxPart(trim, 0.0, -h / 2.0 - 0.65, s * 1.6, ww * 2.0 + 2.0, 1.6, 11.0)
                val jn = 1 + n % 5
                for (d in doubleArrayOf(-1.0, 1.0)) {
                    boxPart(CHROME, d * ww * 0.75, h * 0.25, s * 4.9, ww * 0.42, 1.5, 1.0)
                    if (n > 3) boxPart(BLACK, d * (ww - 4.0), 1.0, -s * 6.0, 6.0, h + 1.0, 14.0)
                    for (a in 0 until jn) {
                        val x = d * (7.0 + a * (ww - 11.0) / jn)
                        boxPart(if (n % 2 != 0) trim else CHROME, x, 1.0, s * 5.9, 2.8, 8.0 + 2.0 * (n % 4), 3.0)
                        boxPart(DARK, x, 2.0, s * 7.6, 1.2, 1.2, 0.6)
                    }
                    if (n >= 6) {
                        boxPart(BLACK, d * ww * 0.51, 7.0, s * 8.0, 3.0, 18.0, 3.0)
                        boxPart(trim, d * ww * 0.51, 16.0, s * 8.0, 3.0, 2.0, 3.0)
                    }
                    if (n == 2 || n == 5) ringPart(ORANGE, d * 15.0, 0.0, s * 6.0, 3.0, 1.8, 3.0)
                }
                if (n >= 6) boxPart(if (n == 9) trim else BLACK, 0.0, 16.0, s * 8.0, ww * 1.02, 2.7, 3.3)
                if (n == 9) boxPart(CHROME, 0.0, 10.0, s * 8.0, ww * 0.99, 1.6, 2.2)
            }
            3, 4 -> {
                val front = kind == 3
                val s = if (front) 1.0 else -1.0
                for (d in doubleArrayOf(-1.0, 1.0)) {
                    val side = if (d > 0) "L" else "R"
                    start((if (front) "lamp" else "red") + side, d * (W - 15.0), if (front) F else B - 10.0, s * (L + 1.6))
                    val light = if (front) (if (n == 2 || n == 6) ORANGE else ICE) else RED
                    boxPart(BLACK, 0.0, 0.0, 0.0, 20.0, 11.0, 3.5)
                    val z = s * 2.3
                    if (n in listOf(0, 1, 2, 5, 6)) {
                        val num = intArrayOf(1, 2, 2, 0, 0, 3, 1)[n]
                        val rr = if (num == 1) 4.95 else if (num == 2) 4.55 else 3.08
                        for (j in 0 until num) {
                            val x = (j - (num - 1) / 2.0) * rr * 2.07
                            ringPart(CHROME, x, 0.0, z, rr, 0.0, 1.5)
                            ringPart(light, x, 0.0, z + s * 0.94, rr * 0.86, if (n == 1 || n == 6) rr * 0.56 else 0.0, 0.8)
                            if (n == 2 || n == 6) boxPart(BLACK, x, 0.0, z + s * 1.55, 2.0 * rr, 1.0, 0.5)
                            if (n == 6) boxPart(BLACK, x, 0.0, z + s * 1.58, 1.0, 2.0 * rr, 0.55)
                        }
                        if (num == 1) for (a in doubleArrayOf(-1.0, 1.0)) boxPart(ORANGE, a * 7.0, 0.0, z, 1.6, 7.0, 1.4)
                    } else {
                        val cnt = when (n) {
                            3 -> 1; 4 -> 2; 7 -> 3; 8 -> 5; else -> 7
                        }
                        for (j in 0 until cnt) {
                            val t = (j + 0.5) / cnt - 0.5
                            if (n >= 8) {
                                boxPart(light, t * 17.0, 0.0, z, 11.0 / cnt, 7.0, 1.45, d * (if (n == 9) -0.32 else 0.08))
                            } else {
                                boxPart(light, 0.0, t * 8.0, z, 17.0 - j * 1.5, 5.7 / cnt, 1.65, d * (if (n == 7) 0.09 else 0.0))
                            }
                        }
                    }
                    if (!front) boxPart(if (d > 0) ORANGE else ICE, d * 7.0, -4.2, s * 3.25, 3.0, 1.2, 1.0)
                }
            }
            5 -> {
                start("mask", 0.0, F, L - 0.45)
                boxPart(DARK, 0.0, 0.0, 0.0, 2.0 * W - 8.0, 12.4, 4.0)
                val count = 3 + n % 5
                if (n < 5) {
                    for (j in 0 until count) {
                        boxPart(if (n % 2 != 0) trim else CHROME, 0.0, ((j + 0.5) / count - 0.5) * 10.0, 2.33, 2.0 * W - 52.0, 5.6 / count, 1.0)
                    }
                } else {
                    for (j in 0 until count * 2) {
                        boxPart(
                            if (n % 2 != 0) trim else CHROME,
                            ((j + 0.5) / (count * 2) - 0.5) * (2.0 * W - 53.0), 0.0, 2.33,
                            (W - 26.0) * 0.6 / count, 10.0, 1.0, if (n == 9) 0.26 else 0.0,
                        )
                    }
                }
                boxPart(trim, 0.0, 0.0, 3.45, 5.0, 5.0, 1.7, PI / 4)
            }
            6 -> {
                val ww = 21.0 + 3.0 * (n % 5)
                val h = 5.0 + n * 1.45
                start("boost", 0.0, B, L * 0.6)
                boxPart(BLACK, 0.0, h * 0.37, 0.0, ww, h * 0.74 + 4.0, 24.0)
                boxPart(trim, 0.0, h * 0.83, 0.0, ww + 3.0, 3.0, 25.0)
                if (n < 5) {
                    for (j in 0..n) {
                        boxPart(DARK, ((j + 0.5) / (n + 1) - 0.5) * ww, h * 0.52, 12.4, ww * 0.8 / (n + 1), h * 0.5, 1.5)
                    }
                } else {
                    val num = 2 + n % 3
                    for (j in 0 until num) {
                        val x = ((j + 0.5) / num - 0.5) * ww
                        ringPart(CHROME, x, h + 1.0, 3.0, ww * 0.46 / num, 0.0, 21.0)
                        ringPart(DARK, x, h + 1.0, 14.0, ww * 0.4 / num, 0.0, 2.0)
                        boxPart(trim, x, h + 1.0, 15.2, ww * 0.74 / num, 0.9, 0.6)
                    }
                }
            }
            7 -> {
                val base = if (short) H else B
                val h = 5.0 + n * 2.4
                val ww = W - 10.0 + n * 1.65
                start("spoiler", 0.0, base + 1.0, -L + (if (short) 41.0 else 16.0))
                for (d in doubleArrayOf(-1.0, 1.0)) {
                    boxPart(BLACK, d * ww * 0.57, h / 2.0 - 1.0, 0.0, 2.5, h + 5.0, 7.0)
                    boxPart(trim, d * ww, h, 0.0, 1.65, 6.0 + n * 0.75, 12.0 + n * 0.8)
                }
                boxPart(BLACK, 0.0, h, 0.0, 2.0 * ww, 2.4, 11.0 + n * 0.65)
                boxPart(trim, 0.0, h + 1.0, -6.0 - n * 0.32, 2.0 * ww, 1.0, 1.6)
                if (n > 5) boxPart(BLACK, 0.0, h - 5.0, 1.0, 2.0 * ww, 1.4, 8.0)
            }
            8 -> {
                for (k in listOf("wheelFL", "wheelFR", "wheelBL", "wheelBR")) {
                    val d = if (k.endsWith("L")) 1.0 else -1.0
                    val dd = R * (if (truck) 0.49 else 0.61)
                    val ww = if (truck) 10.0 else 7.0
                    start("rim$k", d * (ww + 1.45), 0.0, 0.0)
                    ringPart(DARK, 0.0, 0.0, 0.0, dd, 0.0, 1.5, d)
                    ringPart(trim, d * 0.8, 0.0, 0.0, dd, dd - 1.05, 0.85, d)
                    val num = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 12, 16)[n]
                    for (j in 0 until num) {
                        val a = j * PI * 2.0 / num
                        val pts = ArrayList<DoubleArray>(8)
                        for (q in doubleArrayOf(0.75, 1.5)) {
                            for (pair in arrayOf(doubleArrayOf(1.0, -1.0), doubleArrayOf(dd - 0.6, -1.0), doubleArrayOf(dd - 0.6, 1.0), doubleArrayOf(1.0, 1.0))) {
                                val t = pair[0]
                                val vv = pair[1]
                                val e = vv * (if (n > 5) 0.46 else 1.06) + (if (n % 2 != 0) 0.15 * t else 0.0)
                                pts += doubleArrayOf(d * q, t * cos(a) - e * sin(a), d * (t * sin(a) + e * cos(a)))
                            }
                        }
                        poly(
                            trim, pts,
                            listOf(
                                intArrayOf(0, 3, 2, 1), intArrayOf(4, 5, 6, 7), intArrayOf(0, 1, 5, 4),
                                intArrayOf(1, 2, 6, 5), intArrayOf(2, 3, 7, 6), intArrayOf(3, 0, 4, 7),
                            ),
                        )
                    }
                    ringPart(CHROME, 1.6 * d, 0.0, 0.0, 2.0, 0.0, 0.7, d)
                }
            }
            9 -> {
                start("bar", 0.0, H + 1.0, 0.0)
                val cnt = 2 + n % 5
                boxPart(BLACK, 0.0, 2.0, 0.0, 53.0, 4.0, 8.0)
                for (j in 0 until cnt) {
                    val x = (j - (cnt - 1) / 2.0) * 8.6
                    if (n < 5) {
                        ringPart(BLACK, x, 7.0, 0.0, 4.2, 0.0, 6.0)
                        ringPart(if (n % 2 != 0) ORANGE else ICE, x, 7.0, 3.3, 3.3, 0.0, 1.0)
                    } else {
                        boxPart(if (j % 2 != 0) trim else ICE, x, 6.0, 0.0, 8.0, 4.5, 7.0)
                    }
                }
            }
            10 -> {
                val length = (IronYardData.skirtLengths[carIndex] - R - 4.0) * 2.0
                for (d in doubleArrayOf(-1.0, 1.0)) {
                    start(if (d == 1.0) "skirtL" else "skirtR", d * W, R * 0.72, 0.0)
                    boxPart(BLACK, 0.0, 0.0, 0.0, 6.0, 5.0 + n * 0.45, length)
                    boxPart(trim, d * 2.0, -2.0, 0.0, 6.0, 1.75, length + 1.0)
                    for (j in 0..n) {
                        boxPart(CHROME, d * 3.45, 1.0, ((j + 0.5) / (n + 1) - 0.5) * length, 1.3, 4.0, 2.0)
                    }
                }
            }
            11 -> {
                start("exhaust", 0.0, R - 7.0, -L)
                for (d in doubleArrayOf(-1.0, 1.0)) {
                    val cnt = n % 3 + 1
                    val rr = if (cnt == 3) 2.55 else 3.15
                    for (j in 0 until cnt) {
                        val x = d * ((if (n < 5) W - 10.0 else 10.0) - j * (2.0 * rr + 1.0) * (if (n < 5) 1.0 else -1.0))
                        val z = -3.0 - n * 0.45
                        ringPart(if (n % 2 != 0) trim else CHROME, x, 0.0, z, rr, rr * 0.76, 21.0)
                        ringPart(DARK, x, 0.0, z - 9.9, rr * 0.8, 0.0, 1.0)
                    }
                }
            }
            else -> return emptyList()
        }

        // Convert mutable builders into immutable specs.
        for (part in out) {
            val map = builders[part] ?: continue
            for ((name, mb) in map) {
                part.meshes[name] = MeshSpec(mb.vertices.toFloatArray(), mb.indices.toIntArray())
            }
        }
        // Every built part from this builder must have at least one mesh.
        return out
    }

    private class MutableMesh {
        val vertices = ArrayList<Float>(128)
        val indices = ArrayList<Int>(128)
    }

    private fun dist(a: DoubleArray, b: DoubleArray): Double {
        val dx = a[0] - b[0]
        val dy = a[1] - b[1]
        val dz = a[2] - b[2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}
