package org.oncraft.navmesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavMeshBuilderTest {
    @Test
    fun `builds a navmesh for a flat quad`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        assertTrue(data.navMesh.maxTiles > 0)
        assertTrue(data.navMesh.getParams() != null)
    }

    @Test
    fun `rejects malformed geometry`() {
        val config = NavMeshTestGeometry.config
        assertTrue(
            runCatching { NavMeshBuilder.build(floatArrayOf(0f, 0f, 0f), intArrayOf(0, 1, 2), config) }
                .isFailure,
        )
        assertTrue(
            runCatching {
                NavMeshBuilder.build(
                    floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
                    intArrayOf(0, 1, 9),
                    config,
                )
            }.isFailure,
        )
    }

    @Test
    fun `rejects invalid configuration`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(10f)
        assertTrue(
            runCatching {
                NavMeshBuilder.build(
                    vertices,
                    indices,
                    NavMeshTestGeometry.config.copy(agentRadius = 0f),
                )
            }.isFailure,
        )
        assertTrue(
            runCatching {
                NavMeshBuilder.build(
                    vertices,
                    indices,
                    NavMeshTestGeometry.config.copy(agentMaxSlopeDegrees = 95f),
                )
            }.isFailure,
        )
    }

    @Test
    fun `build is deterministic for identical input`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val first = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)
        val second = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        assertEquals(first.navMesh.maxTiles, second.navMesh.maxTiles)
        assertEquals(first.navMesh.params.maxTiles, second.navMesh.params.maxTiles)
    }
}
