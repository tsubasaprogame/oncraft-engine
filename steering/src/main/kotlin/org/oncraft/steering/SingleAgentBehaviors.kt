package org.oncraft.steering

/**
 * Single-agent steering behaviors.
 *
 * Every function is pure: it reads immutable agent/target state and returns a force already
 * limited to the agent's [SteeringAgent.maxForce]. Forces are expressed in the same units as
 * `mass * acceleration`; [SteeringSystem] divides by mass during integration.
 *
 * No behavior reads a clock or a random generator. Behaviors that need evolution between ticks
 * take explicit caller-owned state ([WanderState], [PathFollowState]).
 */
object Seek {
    /** Steers toward [target] at full speed. */
    fun force(agent: SteeringAgent, target: SteeringVec2): SteeringVec2 {
        val desired = (target - agent.position).normalizedOrZero().scale(agent.maxSpeed)
        return (desired - agent.velocity).limited(agent.maxForce)
    }
}

object Flee {
    /** Steers directly away from [target] at full speed. */
    fun force(agent: SteeringAgent, target: SteeringVec2): SteeringVec2 {
        val desired = (agent.position - target).normalizedOrZero().scale(agent.maxSpeed)
        return (desired - agent.velocity).limited(agent.maxForce)
    }
}

object Arrive {
    /**
     * Moves toward [target], reducing desired speed linearly inside [SteeringConfig.slowRadius]
     * and returning zero inside [SteeringConfig.arrivalRadius].
     */
    fun force(
        agent: SteeringAgent,
        target: SteeringVec2,
        config: SteeringConfig = SteeringConfig(),
    ): SteeringVec2 {
        val offset = target - agent.position
        val distance = offset.length()
        if (distance <= config.arrivalRadius) return SteeringVec2.ZERO

        val speed = if (distance >= config.slowRadius) {
            agent.maxSpeed
        } else {
            agent.maxSpeed * (distance / config.slowRadius)
        }
        val desired = offset.normalizedOrZero().scale(speed)
        return (desired - agent.velocity).limited(agent.maxForce)
    }
}

object Pursue {
    /**
     * Seeks a linear prediction of [target].
     *
     * [predictionTicks] is explicit and non-negative; [tickSeconds] converts ticks to seconds.
     * Prediction is `target.position + target.velocity * predictionTicks * tickSeconds`.
     */
    fun force(
        agent: SteeringAgent,
        target: SteeringAgent,
        predictionTicks: Int,
        tickSeconds: Double,
    ): SteeringVec2 {
        SteeringMath.nonNegativeInt(predictionTicks, "predictionTicks")
        SteeringMath.finitePositive(tickSeconds, "tickSeconds")
        val horizonSeconds = predictionTicks.toDouble() * tickSeconds
        val predicted = target.position + target.velocity.scale(horizonSeconds)
        return Seek.force(agent, predicted)
    }
}

object Evade {
    /** Flees a linear prediction of [target] using the same explicit horizon as [Pursue]. */
    fun force(
        agent: SteeringAgent,
        target: SteeringAgent,
        predictionTicks: Int,
        tickSeconds: Double,
    ): SteeringVec2 {
        SteeringMath.nonNegativeInt(predictionTicks, "predictionTicks")
        SteeringMath.finitePositive(tickSeconds, "tickSeconds")
        val horizonSeconds = predictionTicks.toDouble() * tickSeconds
        val predicted = target.position + target.velocity.scale(horizonSeconds)
        return Flee.force(agent, predicted)
    }
}

/**
 * Caller-owned wander state.
 *
 * The angle is advanced by exactly one deterministic step per [advance] call. The sequence is
 * derived from [seed] and a monotonically increasing step counter; there is no RNG, wall clock
 * or shared global. Two states created with the same seed and initial angle produce the same
 * sequence. Call [reset] before replaying a scenario.
 */
class WanderState(
    val seed: Long,
    initialAngle: Double = 0.0,
) {
    private val initialAngleValue: Double = SteeringMath.normalizeAngle(initialAngle)

    var angle: Double = initialAngleValue
        private set

    var step: Long = 0L
        private set

    fun advance(jitter: Double): Double {
        SteeringMath.finiteNonNegative(jitter, "jitter")
        val delta = jitter * SteeringMath.signedUnit(seed, step)
        step = if (step == Long.MAX_VALUE) Long.MAX_VALUE else step + 1L
        angle = SteeringMath.normalizeAngle(angle + delta)
        return angle
    }

    fun reset() {
        angle = initialAngleValue
        step = 0L
    }
}

object Wander {
    /**
     * Point on the wander circle for this tick. This advances [state] once.
     *
     * The circle centre is ahead of the agent along its velocity (or along [WanderState.angle]
     * when the agent is stationary). The returned point is always exactly
     * [SteeringConfig.wanderRadius] from that centre.
     */
    fun target(
        agent: SteeringAgent,
        state: WanderState,
        config: SteeringConfig = SteeringConfig(),
    ): SteeringVec2 {
        val angle = state.advance(config.wanderJitter)
        val forward = if (agent.velocity.isZero()) {
            SteeringVec2.fromAngle(state.angle)
        } else {
            agent.velocity.normalizedOrZero()
        }
        val center = agent.position + forward.scale(config.wanderDistance)
        return center + SteeringVec2.fromAngle(angle).scale(config.wanderRadius)
    }

    /** Seeks the wander target; advances [state] exactly once. */
    fun force(
        agent: SteeringAgent,
        state: WanderState,
        config: SteeringConfig = SteeringConfig(),
    ): SteeringVec2 = Seek.force(agent, target(agent, state, config))
}
