package org.oncraft.steering

/**
 * Immutable steering agent state.
 *
 * [id] is a stable, non-negative identifier. Collections in this module always order agents by
 * [id], never by insertion or hash order. [position] is world units, [velocity] world units per
 * second, [maxSpeed] world units per second, [maxForce] force units and [mass] mass units.
 *
 * [radius] is used by local avoidance and separation, not by a collision solver.
 */
data class SteeringAgent(
    val id: Long,
    val position: SteeringVec2,
    val velocity: SteeringVec2 = SteeringVec2.ZERO,
    val maxSpeed: Double = 1.0,
    val maxForce: Double = 1.0,
    val radius: Double = 0.5,
    val mass: Double = 1.0,
) {
    init {
        require(id >= 0L) { "agent id must be >= 0: $id" }
        SteeringMath.finitePositive(maxSpeed, "maxSpeed")
        SteeringMath.finitePositive(maxForce, "maxForce")
        SteeringMath.finitePositive(radius, "radius")
        SteeringMath.finitePositive(mass, "mass")
    }

    fun withPosition(position: SteeringVec2): SteeringAgent = copy(position = position)

    fun withVelocity(velocity: SteeringVec2): SteeringAgent = copy(velocity = velocity)

    override fun toString(): String =
        "agent(id=$id, pos=$position, vel=$velocity, maxSpeed=${maxSpeed.toShortString()}, " +
            "maxForce=${maxForce.toShortString()}, radius=${radius.toShortString()}, " +
            "mass=${mass.toShortString()})"
}
