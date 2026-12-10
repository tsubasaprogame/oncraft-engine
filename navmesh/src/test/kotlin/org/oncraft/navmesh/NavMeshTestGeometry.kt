package org.oncraft.navmesh

internal object NavMeshTestGeometry {
    val config = NavMeshConfig(
        cellSize = 0.25f,
        cellHeight = 0.1f,
        agentHeight = 1.8f,
        agentRadius = 0.3f,
        agentMaxClimb = 0.4f,
        agentMaxSlopeDegrees = 45f,
        regionMinSize = 4,
        regionMergeSize = 8,
        edgeMaxLen = 12f,
        edgeMaxError = 1.3f,
        vertsPerPoly = 6,
        detailSampleDist = 6f,
        detailSampleMaxError = 1f,
    )

    /** A horizontal square centered at the origin with an upward normal. */
    fun quad(size: Float, y: Float = 0f): Pair<FloatArray, IntArray> {
        val half = size / 2f
        val vertices = floatArrayOf(
            -half, y, -half,
            half, y, -half,
            half, y, half,
            -half, y, half,
        )
        val indices = intArrayOf(0, 2, 1, 0, 3, 2)
        return vertices to indices
    }

    /** A sloped quad rising along +x. */
    fun ramp(halfWidth: Float, zHalf: Float, height: Float): Pair<FloatArray, IntArray> {
        val vertices = floatArrayOf(
            -halfWidth, 0f, -zHalf,
            halfWidth, height, -zHalf,
            halfWidth, height, zHalf,
            -halfWidth, 0f, zHalf,
        )
        val indices = intArrayOf(0, 2, 1, 0, 3, 2)
        return vertices to indices
    }

    /** A closed axis-aligned box, outward winding. */
    fun box(min: NavVec3, max: NavVec3): Pair<FloatArray, IntArray> {
        val vertices = floatArrayOf(
            min.x, min.y, min.z,
            max.x, min.y, min.z,
            max.x, max.y, min.z,
            min.x, max.y, min.z,
            min.x, min.y, max.z,
            max.x, min.y, max.z,
            max.x, max.y, max.z,
            min.x, max.y, max.z,
        )
        val indices = intArrayOf(
            0, 2, 1, 0, 3, 2, // -z
            4, 5, 6, 4, 6, 7, // +z
            0, 1, 5, 0, 5, 4, // -y
            3, 7, 6, 3, 6, 2, // +y
            0, 4, 7, 0, 7, 3, // -x
            1, 2, 6, 1, 6, 5, // +x
        )
        return vertices to indices
    }

    fun merge(vararg meshes: Pair<FloatArray, IntArray>): Pair<FloatArray, IntArray> {
        val vertices = ArrayList<Float>()
        val indices = ArrayList<Int>()
        for ((meshVertices, meshIndices) in meshes) {
            val base = vertices.size / 3
            meshVertices.forEach { vertices.add(it) }
            meshIndices.forEach { indices.add(it + base) }
        }
        return vertices.toFloatArray() to indices.toIntArray()
    }
}
