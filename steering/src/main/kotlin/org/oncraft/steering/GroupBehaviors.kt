package org.oncraft.steering

/**
 * Deterministic neighbor lookup.
 *
 * Candidates are caller-owned and must have unique ids. Results are ordered by squared distance
 * then by [SteeringAgent.id]; ties never depend on caller list order or hash iteration. Exactly
 * [maxNeighbors] entries are returned when enough candidates are in range.
 */
object SteeringNeighbors {
    fun query(
        agent: SteeringAgent,
        candidates: List<SteeringAgent>,
        radius: Double,
        maxNeighbors: Int,
    ): List<SteeringAgent> {
        SteeringMath.finiteNonNegative(radius, "radius")
        SteeringMath.nonNegativeInt(maxNeighbors, "maxNeighbors")
        if (maxNeighbors == 0 || candidates.isEmpty()) return emptyList()

        val radiusSquared = radius * radius
        val hits = ArrayList<Hit>(candidates.size)
        for (other in candidates) {
            if (other.id == agent.id) continue
            val distanceSquared = agent.position.distanceSquaredTo(other.position)
            if (distanceSquared <= radiusSquared) {
                hits.add(Hit(other, distanceSquared))
            }
        }
        if (hits.isEmpty()) return emptyList()
        hits.sortWith(HitOrder)
        val count = minOf(maxNeighbors, hits.size)
        val result = ArrayList<SteeringAgent>(count)
        for (i in 0 until count) result.add(hits[i].agent)
        return result
    }

    /** Neighbors inside [SteeringConfig.separationRadius], capped by [SteeringConfig.maxNeighbors]. */
    fun separationNeighbors(
        agent: SteeringAgent,
        candidates: List<SteeringAgent>,
        config: SteeringConfig,
    ): List<SteeringAgent> = query(agent, candidates, config.separationRadius, config.maxNeighbors)

    /** Neighbors inside [SteeringConfig.neighborRadius], capped by [SteeringConfig.maxNeighbors]. */
    fun flockNeighbors(
        agent: SteeringAgent,
        candidates: List<SteeringAgent>,
        config: SteeringConfig,
    ): List<SteeringAgent> = query(agent, candidates, config.neighborRadius, config.maxNeighbors)

    private data class Hit(val agent: SteeringAgent, val distanceSquared: Double)

    private val HitOrder: Comparator<Hit> =
        compareBy<Hit> { it.distanceSquared }.thenBy { it.agent.id }
}

object Separation {
    /**
     * Pushes away from close neighbors. Each neighbor contributes a unit repulsion scaled by
     * `1 - distance / separationRadius`; exact overlaps use an id-derived fixed axis.
     */
    fun force(
        agent: SteeringAgent,
        neighbors: List<SteeringAgent>,
        config: SteeringConfig = SteeringConfig(),
    ): SteeringVec2 {
        val near = SteeringNeighbors.separationNeighbors(agent, neighbors, config)
        if (near.isEmpty()) return SteeringVec2.ZERO

        var sum = SteeringVec2.ZERO
        for (other in near) {
            val offset = agent.position - other.position
            val distance = offset.length()
            val weight = if (distance <= SteeringMath.EPSILON) {
                1.0
            } else {
                (1.0 - distance / config.separationRadius).coerceIn(0.0, 1.0)
            }
            val direction = if (distance <= SteeringMath.EPSILON) {
                SteeringMath.overlapDirection(agent.id, other.id)
            } else {
                offset.normalizedOrZero()
            }
            sum += direction.scale(weight)
        }
        return sum.limited(agent.maxForce)
    }
}

object Alignment {
    /** Steers the agent's velocity toward the average neighbor velocity. */
    fun force(
        agent: SteeringAgent,
        neighbors: List<SteeringAgent>,
        config: SteeringConfig = SteeringConfig(),
    ): SteeringVec2 {
        val near = SteeringNeighbors.flockNeighbors(agent, neighbors, config)
        if (near.isEmpty()) return SteeringVec2.ZERO

        var sum = SteeringVec2.ZERO
        for (other in near) sum += other.velocity
        val average = sum.scale(1.0 / near.size)
        val desired = average.normalizedOrZero().scale(agent.maxSpeed)
        return (desired - agent.velocity).limited(agent.maxForce)
    }
}

object Cohesion {
    /** Seeks the centroid of in-range flock neighbors. */
    fun force(
        agent: SteeringAgent,
        neighbors: List<SteeringAgent>,
        config: SteeringConfig = SteeringConfig(),
    ): SteeringVec2 {
        val near = SteeringNeighbors.flockNeighbors(agent, neighbors, config)
        if (near.isEmpty()) return SteeringVec2.ZERO

        var sum = SteeringVec2.ZERO
        for (other in near) sum += other.position
        val centroid = sum.scale(1.0 / near.size)
        return Seek.force(agent, centroid)
    }
}
