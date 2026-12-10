package org.oncraft.steering

/**
 * One weighted behavior output before blending.
 *
 * Lower [priority] values are accumulated first. Within equal priority the [label] is the
 * tie-breaker, then the contribution's position in the caller's list. This makes blending
 * independent of list order whenever labels/priorities are distinct.
 */
data class SteeringContribution(
    val label: String,
    val force: SteeringVec2,
    val weight: Double = 1.0,
    val priority: Int = 0,
) {
    init {
        require(label.isNotBlank()) { "label must not be blank" }
        SteeringMath.finiteNonNegative(weight, "weight")
    }
}

/**
 * Weighted, prioritized behavior blending.
 *
 * The blended vector is the ordered weighted sum of all contributions, finally limited to
 * [maxForce]. Weights are non-negative; forces are already validated by [SteeringVec2].
 */
object SteeringBlender {
    fun blend(contributions: List<SteeringContribution>, maxForce: Double): SteeringVec2 {
        SteeringMath.finitePositive(maxForce, "maxForce")
        if (contributions.isEmpty()) return SteeringVec2.ZERO

        val ordered = contributions.withIndex().sortedWith(
            compareBy<IndexedValue<SteeringContribution>> { it.value.priority }
                .thenBy { it.value.label }
                .thenBy { it.index },
        )
        var sum = SteeringVec2.ZERO
        for (entry in ordered) {
            sum += entry.value.force.scale(entry.value.weight)
        }
        return sum.limited(maxForce)
    }
}

/** Immutable behavior group evaluated as one blended force. */
class SteeringPipeline(
    contributions: List<SteeringContribution>,
) {
    val contributions: List<SteeringContribution> = contributions.toList()

    fun blend(maxForce: Double): SteeringVec2 = SteeringBlender.blend(contributions, maxForce)
}
