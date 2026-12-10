package org.oncraft.navmesh

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavMeshPathfinderTest {
    @Test
    fun `finds a path across a flat quad`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)
        val pathfinder = data.pathfinder

        val start = NavVec3(-4f, 0f, -4f)
        val end = NavVec3(4f, 0f, 4f)
        val path = pathfinder.findPath(start, end)

        assertEquals(NavPathStatus.FOUND, path.status)
        assertTrue(path.points.size >= 2)
        assertTrue(path.points.first().distanceTo(start) < 1f)
        assertTrue(path.points.last().distanceTo(end) < 1f)
    }

    @Test
    fun `routes around a wall`() {
        val ground = NavMeshTestGeometry.quad(20f)
        val wall = NavMeshTestGeometry.box(
            min = NavVec3(-0.5f, 0f, -5f),
            max = NavVec3(0.5f, 2f, 0f),
        )
        val (vertices, indices) = NavMeshTestGeometry.merge(ground, wall)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        val path = data.pathfinder.findPath(
            NavVec3(-4f, 0f, -2f),
            NavVec3(4f, 0f, -2f),
        )

        assertEquals(NavPathStatus.FOUND, path.status)
        assertTrue(path.points.size >= 3, "a detour around the wall needs intermediate points")
        assertTrue(
            path.points.any { abs(it.z) > 0.5f },
            "the path must leave the wall's z-range, got ${path.points}",
        )
    }

    @Test
    fun `walks up a walkable ramp`() {
        val (vertices, indices) = NavMeshTestGeometry.ramp(6f, 6f, 3f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        val path = data.pathfinder.findPath(
            NavVec3(-4f, 0.8f, -2f),
            NavVec3(4f, 2.2f, 2f),
        )

        assertEquals(NavPathStatus.FOUND, path.status)
        assertTrue(path.points.last().y > 1.5f)
    }

    @Test
    fun `nearest point projects onto the mesh`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(10f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        val nearest = data.pathfinder.nearestPoint(NavVec3(0f, 5f, 0f))
        assertNotNull(nearest)
        assertTrue(abs(nearest.x) < 0.5f)
        assertTrue(abs(nearest.z) < 0.5f)
        assertTrue(abs(nearest.y) < 0.2f)
    }

    @Test
    fun `raycast reports a blocking wall`() {
        val ground = NavMeshTestGeometry.quad(20f)
        val wall = NavMeshTestGeometry.box(
            min = NavVec3(-0.5f, 0f, -5f),
            max = NavVec3(0.5f, 2f, 0f),
        )
        val (vertices, indices) = NavMeshTestGeometry.merge(ground, wall)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        val hit = data.pathfinder.raycast(
            NavVec3(-4f, 0f, -2f),
            NavVec3(4f, 0f, -2f),
        )

        assertNotNull(hit)
        assertTrue(hit.fraction in 0f..1f)
        assertTrue(abs(hit.point.z + 2f) < 0.5f)
    }

    @Test
    fun `raycast on open ground does not hit`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        assertNull(data.pathfinder.raycast(NavVec3(-4f, 0f, -4f), NavVec3(4f, 0f, 4f)))
    }

    @Test
    fun `random point is deterministic per seed`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        val first = data.pathfinder.randomPoint(42L)
        val second = data.pathfinder.randomPoint(42L)

        assertNotNull(first)
        assertEquals(first, second)
    }

    @Test
    fun `path finding is deterministic`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val first = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)
        val second = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)

        val start = NavVec3(-3f, 0f, -3f)
        val end = NavVec3(3f, 0f, 3f)
        val firstPath = first.pathfinder.findPath(start, end)
        val secondPath = second.pathfinder.findPath(start, end)

        assertEquals(firstPath.status, secondPath.status)
        assertEquals(firstPath.points.size, secondPath.points.size)
        firstPath.points.zip(secondPath.points).forEach { (a, b) ->
            assertTrue(abs(a.x - b.x) < 1e-6f)
            assertTrue(abs(a.y - b.y) < 1e-6f)
            assertTrue(abs(a.z - b.z) < 1e-6f)
        }
    }
}
