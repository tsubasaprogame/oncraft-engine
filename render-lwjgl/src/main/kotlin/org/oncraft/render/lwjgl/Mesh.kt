package org.oncraft.render.lwjgl

import org.joml.Math

class Mesh(val vertices: FloatArray, val indices: IntArray) {
    companion object {
        fun cube(): Mesh {
            val vertices = mutableListOf<Float>()
            val indices = mutableListOf<Int>()
            faces.forEach { face ->
                val base = vertices.size / 6
                face.corners.forEach { corner ->
                    vertices.addAll(corner + face.normal)
                }
                indices.addAll(
                    listOf(base, base + 1, base + 2, base, base + 2, base + 3),
                )
            }
            return Mesh(vertices.toFloatArray(), indices.toIntArray())
        }

        /** Low-poly ship pointing along local +Z; each triangle owns a flat normal. */
        fun ship(): Mesh {
            val vertices = mutableListOf<Float>()
            val indices = mutableListOf<Int>()
            fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
            fun triangle(a: FloatArray, b: FloatArray, c: FloatArray) {
                val ux = b[0] - a[0]
                val uy = b[1] - a[1]
                val uz = b[2] - a[2]
                val vx = c[0] - a[0]
                val vy = c[1] - a[1]
                val vz = c[2] - a[2]
                val nx = uy * vz - uz * vy
                val ny = uz * vx - ux * vz
                val nz = ux * vy - uy * vx
                val length = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                require(length > 0f) { "Degenerate ship triangle" }
                val base = vertices.size / 6
                for (p in arrayOf(a, b, c)) {
                    vertices.addAll(listOf(p[0], p[1], p[2], nx / length, ny / length, nz / length))
                }
                indices.addAll(listOf(base, base + 1, base + 2))
            }

            val nose = point(0f, 0f, 0.85f)
            val spine = point(0f, 0.22f, -0.25f)
            val keel = point(0f, -0.16f, -0.30f)
            val left = point(-0.23f, 0.04f, 0.15f)
            val right = point(0.23f, 0.04f, 0.15f)
            val rearLeft = point(-0.22f, 0.02f, -0.65f)
            val rearRight = point(0.22f, 0.02f, -0.65f)
            triangle(nose, right, spine)
            triangle(nose, spine, left)
            triangle(spine, right, rearRight)
            triangle(spine, rearLeft, left)
            triangle(spine, rearRight, rearLeft)
            triangle(nose, keel, right)
            triangle(nose, left, keel)
            triangle(keel, rearRight, right)
            triangle(keel, left, rearLeft)
            triangle(keel, rearLeft, rearRight)
            for (side in listOf(-1f, 1f)) {
                val front = point(side * 0.20f, 0.02f, 0.12f)
                val tip = point(side * 0.85f, -0.01f, -0.42f)
                val back = point(side * 0.22f, 0.02f, -0.63f)
                val frontBottom = point(front[0], -0.06f, front[2])
                val tipBottom = point(tip[0], -0.06f, tip[2])
                val backBottom = point(back[0], -0.06f, back[2])
                if (side > 0f) {
                    triangle(front, tip, back)
                    triangle(frontBottom, backBottom, tipBottom)
                } else {
                    triangle(front, back, tip)
                    triangle(frontBottom, tipBottom, backBottom)
                }
                triangle(front, frontBottom, tip)
                triangle(tip, frontBottom, tipBottom)
                triangle(tip, tipBottom, back)
                triangle(back, tipBottom, backBottom)
                triangle(back, backBottom, front)
                triangle(front, backBottom, frontBottom)
                // Raised wingtip fins keep the silhouette legible from above and alongside.
                val fin = point(side * 0.73f, 0.15f, -0.43f)
                triangle(front, tip, fin)
                triangle(tip, back, fin)
            }
            return Mesh(vertices.toFloatArray(), indices.toIntArray())
        }

        fun sphere(segments: Int = 24, rings: Int = 12): Mesh {
            require(segments >= 3) { "Sphere needs at least three segments" }
            require(rings >= 2) { "Sphere needs at least two rings" }
            val vertices = mutableListOf<Float>()
            val indices = mutableListOf<Int>()
            for (ring in 0..rings) {
                val v = ring.toFloat() / rings
                val phi = Math.PI.toFloat() * v
                for (segment in 0..segments) {
                    val u = segment.toFloat() / segments
                    val theta = 2f * Math.PI.toFloat() * u
                    val x = Math.sin(phi) * Math.cos(theta)
                    val y = Math.cos(phi)
                    val z = Math.sin(phi) * Math.sin(theta)
                    vertices.addAll(listOf(x, y, z, x, y, z))
                }
            }
            for (ring in 0 until rings) {
                for (segment in 0 until segments) {
                    val a = ring * (segments + 1) + segment
                    val b = a + segments + 1
                    indices.addAll(listOf(a, b, a + 1, a + 1, b, b + 1))
                }
            }
            return Mesh(vertices.toFloatArray(), indices.toIntArray())
        }

        private val faces = listOf(
            Face(
                normal = listOf(0f, 0f, 1f),
                corners = listOf(
                    listOf(-0.5f, -0.5f, 0.5f), listOf(0.5f, -0.5f, 0.5f),
                    listOf(0.5f, 0.5f, 0.5f), listOf(-0.5f, 0.5f, 0.5f),
                ),
            ),
            Face(
                normal = listOf(0f, 0f, -1f),
                corners = listOf(
                    listOf(0.5f, -0.5f, -0.5f), listOf(-0.5f, -0.5f, -0.5f),
                    listOf(-0.5f, 0.5f, -0.5f), listOf(0.5f, 0.5f, -0.5f),
                ),
            ),
            Face(
                normal = listOf(1f, 0f, 0f),
                corners = listOf(
                    listOf(0.5f, -0.5f, 0.5f), listOf(0.5f, -0.5f, -0.5f),
                    listOf(0.5f, 0.5f, -0.5f), listOf(0.5f, 0.5f, 0.5f),
                ),
            ),
            Face(
                normal = listOf(-1f, 0f, 0f),
                corners = listOf(
                    listOf(-0.5f, -0.5f, -0.5f), listOf(-0.5f, -0.5f, 0.5f),
                    listOf(-0.5f, 0.5f, 0.5f), listOf(-0.5f, 0.5f, -0.5f),
                ),
            ),
            Face(
                normal = listOf(0f, 1f, 0f),
                corners = listOf(
                    listOf(-0.5f, 0.5f, 0.5f), listOf(0.5f, 0.5f, 0.5f),
                    listOf(0.5f, 0.5f, -0.5f), listOf(-0.5f, 0.5f, -0.5f),
                ),
            ),
            Face(
                normal = listOf(0f, -1f, 0f),
                corners = listOf(
                    listOf(-0.5f, -0.5f, -0.5f), listOf(0.5f, -0.5f, -0.5f),
                    listOf(0.5f, -0.5f, 0.5f), listOf(-0.5f, -0.5f, 0.5f),
                ),
            ),
        )
    }

    private data class Face(val normal: List<Float>, val corners: List<List<Float>>)
}
