package org.oncraft.navmesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NavMeshCrowdTest {
    @Test
    fun `agent walks toward a requested target`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(40f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)
        val crowd = NavMeshCrowd(data)

        val start = NavVec3(-10f, 0f, -10f)
        val target = NavVec3(10f, 0f, 10f)
        val agent = crowd.addAgent(start)
        assertTrue(crowd.requestMoveTarget(agent, target))

        repeat(600) { crowd.update(1f / 60f) }

        val position = crowd.position(agent)
        assertNotNull(position)
        assertTrue(
            position.distanceTo(target) < start.distanceTo(target) * 0.5f,
            "agent should make significant progress, got $position",
        )
    }

    @Test
    fun `two agents keep separation`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(40f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)
        val crowd = NavMeshCrowd(data)

        val first = crowd.addAgent(NavVec3(-0.4f, 0f, 0f))
        val second = crowd.addAgent(NavVec3(0.4f, 0f, 0f))
        assertTrue(crowd.requestMoveTarget(first, NavVec3(0f, 0f, 12f)))
        assertTrue(crowd.requestMoveTarget(second, NavVec3(0f, 0f, 12f)))

        repeat(180) { crowd.update(1f / 60f) }

        val a = crowd.position(first)
        val b = crowd.position(second)
        assertNotNull(a)
        assertNotNull(b)
        assertTrue(a.distanceTo(b) > 0.25f, "agents must not occupy the same point")
    }

    @Test
    fun `crowd reports stable agent ids`() {
        val (vertices, indices) = NavMeshTestGeometry.quad(20f)
        val data = NavMeshBuilder.build(vertices, indices, NavMeshTestGeometry.config)
        val crowd = NavMeshCrowd(data)

        val first = crowd.addAgent(NavVec3(-2f, 0f, 0f))
        val second = crowd.addAgent(NavVec3(2f, 0f, 0f))

        assertEquals(0, first)
        assertEquals(1, second)
        assertEquals(2, crowd.agentCount)
        assertTrue(crowd.removeAgent(first))
        assertEquals(1, crowd.agentCount)
    }
}
