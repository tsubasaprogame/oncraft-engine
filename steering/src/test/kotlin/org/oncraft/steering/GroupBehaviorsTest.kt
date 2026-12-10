package org.oncraft.steering

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GroupBehaviorsTest {

    private val config = SteeringConfig(
        separationRadius = 2.0,
        neighborRadius = 10.0,
        maxNeighbors = 8,
    )

    private fun agent(
        id: Long,
        x: Double,
        y: Double = 0.0,
        vx: Double = 0.0,
        vy: Double = 0.0,
    ) = SteeringAgent(
        id = id,
        position = SteeringVec2(x, y),
        velocity = SteeringVec2(vx, vy),
        maxSpeed = 2.0,
        maxForce = 5.0,
    )

    @Test
    fun `separation pushes away from a close neighbor`() {
        val self = agent(1L, 0.0)
        val force = Separation.force(self, listOf(self, agent(2L, 1.0)), config)

        assertEquals(-0.5, force.x, 1e-12)
        assertEquals(0.0, force.y, 1e-12)
    }

    @Test
    fun `separation cancels for symmetric neighbors`() {
        val self = agent(1L, 0.0)
        val force = Separation.force(self, listOf(agent(2L, 1.0), agent(3L, -1.0)), config)
        assertEquals(SteeringVec2.ZERO, force)
    }

    @Test
    fun `separation ignores neighbors outside its radius`() {
        val self = agent(1L, 0.0)
        val force = Separation.force(self, listOf(agent(2L, 5.0)), config)
        assertEquals(SteeringVec2.ZERO, force)
    }

    @Test
    fun `separation handles exact overlap deterministically`() {
        val self = agent(1L, 0.0)
        val other = agent(2L, 0.0)

        val first = Separation.force(self, listOf(other), config)
        val second = Separation.force(self, listOf(other), config)
        val swapped = Separation.force(other, listOf(self), config)

        assertEquals(first, second)
        assertEquals(1.0, first.length(), 1e-12)
        assertEquals(first, swapped)
    }

    @Test
    fun `alignment turns toward average neighbor velocity`() {
        val self = agent(1L, 0.0)
        val force = Alignment.force(
            self,
            listOf(agent(2L, 1.0, vx = 1.0), agent(3L, -1.0, vx = 1.0)),
            config,
        )
        assertEquals(2.0, force.x, 1e-12)
        assertEquals(0.0, force.y, 1e-12)
    }

    @Test
    fun `alignment is zero when velocities cancel`() {
        val self = agent(1L, 0.0)
        val force = Alignment.force(
            self,
            listOf(agent(2L, 1.0, vx = 1.0), agent(3L, -1.0, vx = -1.0)),
            config,
        )
        assertEquals(SteeringVec2.ZERO, force)
    }

    @Test
    fun `cohesion seeks the neighbor centroid`() {
        val self = agent(1L, 0.0)
        val force = Cohesion.force(self, listOf(agent(2L, 4.0), agent(3L, 6.0)), config)
        assertEquals(2.0, force.x, 1e-12)
        assertEquals(0.0, force.y, 1e-12)
    }

    @Test
    fun `group behaviors return zero without neighbors`() {
        val self = agent(1L, 0.0)
        assertEquals(SteeringVec2.ZERO, Separation.force(self, listOf(self), config))
        assertEquals(SteeringVec2.ZERO, Alignment.force(self, listOf(self), config))
        assertEquals(SteeringVec2.ZERO, Cohesion.force(self, listOf(self), config))
    }

    @Test
    fun `neighbor query orders by distance then id and excludes self`() {
        val self = agent(1L, 0.0)
        val candidates = listOf(
            self,
            agent(5L, 1.0),
            agent(4L, 1.0),
            agent(7L, 2.0),
            agent(9L, 100.0),
        )

        val ordered = SteeringNeighbors.query(self, candidates, radius = 10.0, maxNeighbors = 8)
        assertEquals(listOf(4L, 5L, 7L), ordered.map { it.id })

        val capped = SteeringNeighbors.query(self, candidates, radius = 10.0, maxNeighbors = 2)
        assertEquals(listOf(4L, 5L), capped.map { it.id })
    }

    @Test
    fun `neighbor query validation`() {
        val self = agent(1L, 0.0)
        assertFailsWith<IllegalArgumentException> {
            SteeringNeighbors.query(self, listOf(self), radius = -1.0, maxNeighbors = 1)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringNeighbors.query(self, listOf(self), radius = 1.0, maxNeighbors = -1)
        }
        assertTrue(SteeringNeighbors.query(self, listOf(self), 1.0, 0).isEmpty())
    }
}
