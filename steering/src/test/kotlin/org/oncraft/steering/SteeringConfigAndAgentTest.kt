package org.oncraft.steering

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SteeringConfigAndAgentTest {

    @Test
    fun `defaults are valid`() {
        val config = SteeringConfig()
        assertEquals(4.0, config.slowRadius)
        assertEquals(12, config.maxNeighbors)
        assertEquals(1.0, SteeringAgent(0L, SteeringVec2.ZERO).maxSpeed)
    }

    @Test
    fun `rejects invalid config`() {
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(arrivalRadius = 5.0, slowRadius = 5.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(arrivalRadius = 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(wanderJitter = -0.1)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(separationRadius = 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(maxNeighbors = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(obstacleMargin = Double.NaN)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringConfig(pathArrivalRadius = 0.0)
        }
    }

    @Test
    fun `rejects invalid obstacles`() {
        assertFailsWith<IllegalArgumentException> {
            SteeringObstacle(SteeringVec2.ZERO, 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringObstacle(SteeringVec2.ZERO, Double.NaN)
        }
    }

    @Test
    fun `rejects invalid agents`() {
        assertFailsWith<IllegalArgumentException> {
            SteeringAgent(-1L, SteeringVec2.ZERO)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringAgent(1L, SteeringVec2.ZERO, maxSpeed = 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringAgent(1L, SteeringVec2.ZERO, maxForce = 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringAgent(1L, SteeringVec2.ZERO, radius = -0.5)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringAgent(1L, SteeringVec2.ZERO, mass = 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringAgent(1L, SteeringVec2(Double.NaN, 0.0))
        }
    }

    @Test
    fun `copy helpers keep identity`() {
        val agent = SteeringAgent(7L, SteeringVec2.ZERO)
        val moved = agent.withPosition(SteeringVec2(2.0, 3.0))
        assertEquals(7L, moved.id)
        assertEquals(SteeringVec2(2.0, 3.0), moved.position)
        assertEquals(SteeringVec2(1.0, 0.0), agent.withVelocity(SteeringVec2(1.0, 0.0)).velocity)
    }
}
