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
