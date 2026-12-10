package org.oncraft.steering

/**
 * Local circle-obstacle avoidance.
 *
 * The force is a lateral push away from the nearest obstacle whose inflated circle
 * (`agent.radius + obstacle.radius + margin`) intersects the look-ahead segment in front of
 * the agent. It is a steering hint only: there is no contact resolution, swept collision or
 * penetration correction.
 */
object ObstacleAvoidance {
    /**
     * @param heading optional explicit forward direction; falls back to normalized velocity.
     *   A stationary agent with zero velocity and no heading produces no force.
     */
    fun force(
        agent: SteeringAgent,
        obstacles: List<SteeringObstacle>,
        config: SteeringConfig = SteeringConfig(),
        heading: SteeringVec2? = null,
    ): SteeringVec2 {
        val forward = heading?.normalizedOrZero()?.takeUnless { it.isZero() }
            ?: agent.velocity.normalizedOrZero()
        if (forward.isZero()) return SteeringVec2.ZERO

        var bestForwardDistance = Double.POSITIVE_INFINITY
        var bestLateral = SteeringVec2.ZERO
        var bestLateralDistance = 0.0
        var found = false

        for (obstacle in obstacles) {
            val offset = obstacle.center - agent.position
            val forwardDistance = offset.dot(forward)
            val combinedRadius = agent.radius + obstacle.radius + config.obstacleMargin
            if (forwardDistance <= 0.0) continue
            if (forwardDistance - combinedRadius > config.obstacleLookAhead) continue

            val lateral = offset - forward.scale(forwardDistance)
            val lateralDistance = lateral.length()
            if (lateralDistance >= combinedRadius) continue

            if (!found || forwardDistance < bestForwardDistance) {
                found = true
                bestForwardDistance = forwardDistance
                bestLateral = lateral
                bestLateralDistance = lateralDistance
            }
        }

        if (!found) return SteeringVec2.ZERO
        val away = if (bestLateralDistance <= SteeringMath.EPSILON) {
            // Dead-on obstacle: choose the left side deterministically.
            SteeringMath.perpendicularLeft(forward)
        } else {
            bestLateral.normalizedOrZero().scale(-1.0)
        }
        return away.scale(agent.maxForce).limited(agent.maxForce)
    }
}

/** Caller-owned waypoint cursor for [PathFollowing]. */
data class PathFollowState(val waypointIndex: Int = 0) {
    init {
        require(waypointIndex >= 0) { "waypointIndex must be >= 0: $waypointIndex" }
    }
}

/** Result of one [PathFollowing.follow] call. [finished] means the final point was reached. */
data class PathFollowResult(
    val force: SteeringVec2,
    val state: PathFollowState,
    val finished: Boolean,
)

/**
 * Follows an ordered list of world-space points, normally a route produced by `:pathfinding`.
 *
 * The cursor advances while the agent is inside [SteeringConfig.pathArrivalRadius]; the force
 * uses [Arrive] toward the current point. When the current point is within
 * [SteeringConfig.pathLookAhead] and another point exists, the force aims one point ahead.
 * The path is caller-owned: the module does not smooth, repair or search it.
 */
object PathFollowing {
    fun follow(
        agent: SteeringAgent,
        path: List<SteeringVec2>,
        state: PathFollowState = PathFollowState(),
        config: SteeringConfig = SteeringConfig(),
    ): PathFollowResult {
        require(path.isNotEmpty()) { "path must contain at least one point" }
        var index = state.waypointIndex.coerceAtMost(path.lastIndex)

        while (index < path.lastIndex &&
            agent.position.distanceTo(path[index]) <= config.pathArrivalRadius
        ) {
            index += 1
        }

        if (agent.position.distanceTo(path[index]) <= config.pathArrivalRadius) {
            return PathFollowResult(
                force = SteeringVec2.ZERO,
                state = PathFollowState(index),
                finished = index == path.lastIndex,
            )
        }

        var target = path[index]
        if (index < path.lastIndex &&
            agent.position.distanceTo(target) <= config.pathLookAhead
        ) {
            target = path[index + 1]
        }
        return PathFollowResult(
            force = Arrive.force(agent, target, config),
            state = PathFollowState(index),
            finished = false,
        )
    }
}
