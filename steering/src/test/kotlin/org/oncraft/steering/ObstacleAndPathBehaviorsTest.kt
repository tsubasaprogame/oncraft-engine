package org.oncraft.steering

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ObstacleAndPathBehaviorsTest {

    private val config = SteeringConfig(
        arrivalRadius = 1.0,
        slowRadius = 4.0,
        obstacleLookAhead = 3.0,
        obstacleMargin = 0.5,
        pathLookAhead = 1.0,
        pathArrivalRadius = 0.5,
    )

    private fun agent(position: SteeringVec2 = SteeringVec2.ZERO) = SteeringAgent(
        id = 1L,
        position = position,
        velocity = SteeringVec2(1.0, 0.0),
        maxSpeed = 2.0,
        maxForce = 5.0,
        radius = 0.5,
    )

    @Test
    fun `obstacle avoidance steers away laterally`() {
        val force = ObstacleAvoidance.force(
            agent(),
            listOf(SteeringObstacle(SteeringVec2(5.0, 1.0), 1.0)),
            config,
        )
        assertEquals(0.0, force.x, 1e-12)
        assertEquals(-5.0, force.y, 1e-12)
    }

    @Test
    fun `obstacle avoidance picks a deterministic side when dead-on`() {
        val obstacle = SteeringObstacle(SteeringVec2(4.0, 0.0), 0.5)
        val first = ObstacleAvoidance.force(agent(), listOf(obstacle), config)
        val second = ObstacleAvoidance.force(agent(), listOf(obstacle), config)

        assertEquals(first, second)
        assertEquals(5.0, first.length(), 1e-12)
        assertEquals(0.0, first.dot(SteeringVec2(1.0, 0.0)), 1e-12)
    }

    @Test
    fun `obstacle avoidance ignores wide, behind and distant obstacles`() {
        val wide = ObstacleAvoidance.force(
            agent(),
            listOf(SteeringObstacle(SteeringVec2(5.0, 3.0), 1.0)),
            config,
        )
        val behind = ObstacleAvoidance.force(
            agent(),
            listOf(SteeringObstacle(SteeringVec2(-5.0, 0.0), 1.0)),
            config,
        )
        val distant = ObstacleAvoidance.force(
            agent(),
            listOf(SteeringObstacle(SteeringVec2(20.0, 0.0), 1.0)),
            config,
        )

        assertEquals(SteeringVec2.ZERO, wide)
        assertEquals(SteeringVec2.ZERO, behind)
        assertEquals(SteeringVec2.ZERO, distant)
    }

    @Test
    fun `stationary agent needs an explicit heading`() {
        val still = agent().withVelocity(SteeringVec2.ZERO)
        val obstacle = SteeringObstacle(SteeringVec2(5.0, 0.0), 1.0)

        assertEquals(SteeringVec2.ZERO, ObstacleAvoidance.force(still, listOf(obstacle), config))
        assertFalse(
            ObstacleAvoidance.force(still, listOf(obstacle), config, SteeringVec2(1.0, 0.0))
                .isZero(),
        )
    }

    @Test
    fun `path following advances past reached waypoints`() {
        val path = listOf(
            SteeringVec2(0.2, 0.0),
            SteeringVec2(5.0, 0.0),
            SteeringVec2(10.0, 0.0),
        )
        val result = PathFollowing.follow(
            agent().withVelocity(SteeringVec2.ZERO),
            path,
            PathFollowState(0),
            config,
        )

        assertEquals(1, result.state.waypointIndex)
        assertFalse(result.finished)
        assertEquals(2.0, result.force.x, 1e-12)
    }

    @Test
    fun `path following looks one point ahead near a waypoint`() {
        val path = listOf(
            SteeringVec2(0.2, 0.0),
            SteeringVec2(0.8, 0.0),
            SteeringVec2(10.0, 0.0),
        )
        val result = PathFollowing.follow(
            agent().withVelocity(SteeringVec2.ZERO),
            path,
            PathFollowState(0),
            config,
        )

        assertEquals(1, result.state.waypointIndex)
        assertEquals(2.0, result.force.x, 1e-12)
    }

    @Test
    fun `path following finishes at the last point`() {
        val path = listOf(SteeringVec2(0.0, 0.0), SteeringVec2(10.0, 0.0))
        val result = PathFollowing.follow(
            agent(SteeringVec2(10.0, 0.0)),
            path,
            PathFollowState(1),
            config,
        )

        assertTrue(result.finished)
        assertEquals(SteeringVec2.ZERO, result.force)
        assertEquals(1, result.state.waypointIndex)
    }

    @Test
    fun `path following arrives slowly on the final leg`() {
        val path = listOf(SteeringVec2(0.0, 0.0), SteeringVec2(10.0, 0.0))
        val result = PathFollowing.follow(
            agent(SteeringVec2(8.0, 0.0)).withVelocity(SteeringVec2.ZERO),
            path,
            PathFollowState(1),
            config,
        )

        assertFalse(result.finished)
        assertEquals(1.0, result.force.length(), 1e-12)
    }

    @Test
    fun `path following rejects an empty path`() {
        assertFailsWith<IllegalArgumentException> {
            PathFollowing.follow(agent(), emptyList(), PathFollowState(), config)
        }
        assertFailsWith<IllegalArgumentException> { PathFollowState(-1) }
    }
}
