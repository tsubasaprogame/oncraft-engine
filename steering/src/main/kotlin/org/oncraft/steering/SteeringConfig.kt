package org.oncraft.steering

/**
 * Tuning shared by behaviors and [SteeringSystem].
 *
 * Radii and look-ahead values are world units. All fields are validated in the constructor.
 * [slowRadius] must be greater than [arrivalRadius] so an arrival force always has a slowdown
 * band; use [Arrive] only with a config that satisfies this.
 */
data class SteeringConfig(
    val arrivalRadius: Double = 1.0,
    val slowRadius: Double = 4.0,
    val wanderRadius: Double = 1.5,
    val wanderDistance: Double = 2.0,
    val wanderJitter: Double = 0.5,
    val separationRadius: Double = 2.0,
    val neighborRadius: Double = 6.0,
    val maxNeighbors: Int = 12,
    val obstacleLookAhead: Double = 3.0,
    val obstacleMargin: Double = 0.5,
    val pathLookAhead: Double = 1.0,
    val pathArrivalRadius: Double = 0.5,
) {
    init {
        SteeringMath.finitePositive(arrivalRadius, "arrivalRadius")
        SteeringMath.finitePositive(slowRadius, "slowRadius")
        require(slowRadius > arrivalRadius) {
            "slowRadius ($slowRadius) must be greater than arrivalRadius ($arrivalRadius)"
        }
        SteeringMath.finitePositive(wanderRadius, "wanderRadius")
        SteeringMath.finiteNonNegative(wanderDistance, "wanderDistance")
        SteeringMath.finiteNonNegative(wanderJitter, "wanderJitter")
        SteeringMath.finitePositive(separationRadius, "separationRadius")
        SteeringMath.finitePositive(neighborRadius, "neighborRadius")
        SteeringMath.nonNegativeInt(maxNeighbors, "maxNeighbors")
        SteeringMath.finitePositive(obstacleLookAhead, "obstacleLookAhead")
        SteeringMath.finiteNonNegative(obstacleMargin, "obstacleMargin")
        SteeringMath.finiteNonNegative(pathLookAhead, "pathLookAhead")
        SteeringMath.finitePositive(pathArrivalRadius, "pathArrivalRadius")
    }
}

/** Immutable circular obstacle for [ObstacleAvoidance]. [radius] is the obstacle's own radius. */
data class SteeringObstacle(
    val center: SteeringVec2,
    val radius: Double,
) {
    init {
        SteeringMath.finitePositive(radius, "obstacle radius")
    }
}
