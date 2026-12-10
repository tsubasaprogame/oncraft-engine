package org.oncraft.steering

import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SingleAgentBehaviorsTest {

    private val config = SteeringConfig(
        arrivalRadius = 1.0,
        slowRadius = 4.0,
        wanderRadius = 2.0,
        wanderDistance = 3.0,
        wanderJitter = 0.4,
    )

    private fun agent(
        id: Long = 1L,
        position: SteeringVec2 = SteeringVec2.ZERO,
        velocity: SteeringVec2 = SteeringVec2.ZERO,
        maxSpeed: Double = 2.0,
        maxForce: Double = 5.0,
    ) = SteeringAgent(id, position, velocity, maxSpeed, maxForce)

    @Test
    fun `seek points toward target`() {
        val force = Seek.force(agent(), SteeringVec2(10.0, 0.0))
        assertEquals(2.0, force.x, 1e-12)
        assertEquals(0.0, force.y, 1e-12)
    }

    @Test
    fun `seek subtracts current velocity`() {
        val force = Seek.force(agent(velocity = SteeringVec2(1.0, 0.0)), SteeringVec2(10.0, 0.0))
        assertEquals(1.0, force.x, 1e-12)
    }

    @Test
    fun `flee points away from target`() {
        val force = Flee.force(agent(), SteeringVec2(10.0, 0.0))
        assertEquals(-2.0, force.x, 1e-12)
        assertEquals(0.0, force.y, 1e-12)
    }

    @Test
    fun `forces respect maxForce`() {
        val limited = agent(maxForce = 0.5)
        val force = Seek.force(limited, SteeringVec2(10.0, 0.0))
        assertEquals(0.5, force.length(), 1e-12)
    }

    @Test
    fun `arrive slows down inside slow radius`() {
        val full = Arrive.force(agent(), SteeringVec2(10.0, 0.0), config)
        assertEquals(2.0, full.length(), 1e-12)

        val half = Arrive.force(agent(), SteeringVec2(2.0, 0.0), config)
        assertEquals(1.0, half.length(), 1e-12)

        val stopped = Arrive.force(agent(), SteeringVec2(0.5, 0.0), config)
        assertEquals(SteeringVec2.ZERO, stopped)
    }

    @Test
    fun `arrive reaches zero exactly at arrival radius`() {
        val atRadius = Arrive.force(agent(), SteeringVec2(1.0, 0.0), config)
        assertEquals(SteeringVec2.ZERO, atRadius)
        val beyond = Arrive.force(agent(), SteeringVec2(1.01, 0.0), config)
        assertTrue(beyond.length() > 0.0)
    }

    @Test
    fun `pursue predicts linear target motion`() {
        val target = SteeringAgent(2L, SteeringVec2(10.0, 0.0), SteeringVec2(0.0, 2.0))
        val force = Pursue.force(agent(), target, predictionTicks = 5, tickSeconds = 1.0)

        assertTrue(force.x > 0.0)
        assertTrue(force.y > 0.0)
        assertEquals(force.x, force.y, 1e-12)
        assertEquals(2.0, force.length(), 1e-12)
    }

    @Test
    fun `pursue with zero prediction equals seek`() {
        val target = SteeringAgent(2L, SteeringVec2(10.0, 0.0), SteeringVec2(0.0, 2.0))
        assertEquals(
            Seek.force(agent(), SteeringVec2(10.0, 0.0)),
            Pursue.force(agent(), target, predictionTicks = 0, tickSeconds = 1.0),
        )
    }

    @Test
    fun `evade predicts and flees`() {
        val target = SteeringAgent(2L, SteeringVec2(10.0, 0.0), SteeringVec2(0.0, 2.0))
        val force = Evade.force(agent(), target, predictionTicks = 5, tickSeconds = 1.0)

        assertTrue(force.x < 0.0)
        assertTrue(force.y < 0.0)
        assertEquals(2.0, force.length(), 1e-12)
    }

    @Test
    fun `pursue and evade reject invalid prediction input`() {
        val target = agent(id = 2L)
        assertFailsWith<IllegalArgumentException> {
            Pursue.force(agent(), target, predictionTicks = -1, tickSeconds = 1.0)
        }
        assertFailsWith<IllegalArgumentException> {
            Evade.force(agent(), target, predictionTicks = 1, tickSeconds = 0.0)
        }
    }

    @Test
    fun `wander target stays on the wander circle`() {
        val state = WanderState(seed = 42L, initialAngle = 0.3)
        val moving = agent(velocity = SteeringVec2(1.0, 0.0))
        val target = Wander.target(moving, state, config)
        val center = moving.position + SteeringVec2(1.0, 0.0).scale(config.wanderDistance)

        assertEquals(config.wanderRadius, target.distanceTo(center), 1e-12)
        assertEquals(1L, state.step)
    }

    @Test
    fun `wander sequence is deterministic and reset restores it`() {
        val first = WanderState(seed = 7L, initialAngle = 0.2)
        val second = WanderState(seed = 7L, initialAngle = 0.2)
        val other = WanderState(seed = 8L, initialAngle = 0.2)
        val agent = agent()

        val firstTargets = List(20) { Wander.target(agent, first, config) }
        val replayTargets = List(20) { Wander.target(agent, second, config) }
        val otherTargets = List(20) { Wander.target(agent, other, config) }

        assertEquals(firstTargets, replayTargets)
        assertNotEquals(firstTargets, otherTargets)

        first.reset()
        assertEquals(firstTargets, List(20) { Wander.target(agent, first, config) })
    }

    @Test
    fun `wander angle stays bounded`() {
        val state = WanderState(seed = 123L, initialAngle = 3.0)
        repeat(1_000) {
            val angle = state.advance(config.wanderJitter)
            assertTrue(angle >= -PI && angle < PI, "angle out of range: $angle")
            assertTrue(angle.isFinite())
        }
    }

    @Test
    fun `wander force is limited`() {
        val state = WanderState(seed = 5L)
        val force = Wander.force(agent(maxForce = 0.75), state, config)
        assertTrue(force.length() <= 0.75 + 1e-12)
    }
}
