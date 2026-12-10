package org.oncraft.race.rules

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Deterministic waypoint-following driver.
 *
 * The controller steers towards the target bearing with wrap-safe angle math, reduces its target
 * speed for sharp headings, and reverses when the target is behind or the car has been stuck at
 * low speed for [WaypointDriverConfig.stuckTicks] consecutive calls.
 *
 * The driver keeps only two counters (low-speed ticks and reverse ticks). It never reads a clock
 * and never uses randomness. Feeding the same sequence of observations from [reset] always
 * produces the same sequence of [DriverInput] values.
 */
class WaypointDriver(
    val config: WaypointDriverConfig = WaypointDriverConfig(),
) {
    private var lowSpeedTicks: Int = 0
    private var reverseTicksRemaining: Int = 0

    val isReversing: Boolean
        get() = reverseTicksRemaining > 0

    /** Clears the stuck/reverse history. Deterministic callers reset both sides of a comparison. */
    fun reset() {
        lowSpeedTicks = 0
        reverseTicksRemaining = 0
    }

    fun drive(observation: DriverObservation): DriverInput {
        val aim = aimPoint(observation)
        val dx = aim.x - observation.position.x
        val dz = aim.z - observation.position.z
        val distance = hypot(dx.toDouble(), dz.toDouble()).toFloat()
        val bearing = if (distance <= POSITION_EPSILON) {
            observation.headingRadians
        } else {
            atan2(dx, dz)
        }
        val angleError = normalizeAngle(bearing - observation.headingRadians)
        val absError = abs(angleError)

        if (reverseTicksRemaining > 0) {
            reverseTicksRemaining -= 1
            trackLowSpeed(observation.speed)
            return reverseInput(angleError)
        }

        trackLowSpeed(observation.speed)
        val targetBehind = absError > config.behindAngleRadians
        val stuck = lowSpeedTicks >= config.stuckTicks
        if (stuck || (targetBehind && observation.speed < config.stuckSpeedThreshold)) {
            lowSpeedTicks = 0
            reverseTicksRemaining = config.reverseTicks
            return reverseInput(angleError)
        }

        val steer = clampSymmetric(angleError * config.steerGain)
        val cornerFactor = when {
            absError <= config.sharpAngleRadians -> 1f
            absError >= config.slowAngleRadians -> 0f
            else -> 1f -
                (absError - config.sharpAngleRadians) /
                (config.slowAngleRadians - config.sharpAngleRadians)
        }
        val desiredSpeed = config.minSpeed +
            (config.maxSpeed - config.minSpeed) * cornerFactor
        val speedError = desiredSpeed - observation.speed

        val throttle: Float
        val brake: Float
        if (speedError >= 0f) {
            throttle = clampUnit(speedError * config.throttleGain)
            brake = 0f
        } else {
            throttle = 0f
            brake = clampUnit(-speedError * config.brakeGain)
        }

        val handbrake = brake > 0f &&
            absError > config.slowAngleRadians &&
            observation.speed > config.maxSpeed * config.handbrakeSpeedFraction

        return DriverInput(
            throttle = throttle,
            steer = steer,
            brake = brake,
            handbrake = handbrake,
        )
    }

    private fun reverseInput(angleError: Float): DriverInput = DriverInput(
        throttle = -config.reverseThrottle,
        // Reversing flips the effect of the front wheels, so aim the nose with the opposite sign.
        steer = clampSymmetric(-angleError * config.steerGain * REVERSE_STEER_SCALE),
        brake = 0f,
        handbrake = false,
    )

    private fun trackLowSpeed(speed: Float) {
        lowSpeedTicks = if (speed < config.stuckSpeedThreshold) {
            (lowSpeedTicks + 1).coerceAtMost(Int.MAX_VALUE)
        } else {
            0
        }
    }

    private fun aimPoint(observation: DriverObservation): DriverPoint {
        val next = observation.nextTarget ?: return observation.target
        val dx = observation.target.x - observation.position.x
        val dz = observation.target.z - observation.position.z
        val distance = hypot(dx.toDouble(), dz.toDouble()).toFloat()
        if (distance >= config.lookAheadDistance) {
            return observation.target
        }
        val blend = config.lookAheadBlend *
            (1f - distance / config.lookAheadDistance).coerceIn(0f, 1f)
        return DriverPoint(
            x = observation.target.x + (next.x - observation.target.x) * blend,
            z = observation.target.z + (next.z - observation.target.z) * blend,
        )
    }

    private companion object {
        const val POSITION_EPSILON = 1e-4f
        const val REVERSE_STEER_SCALE = 0.6f
        const val PI_FLOAT = PI.toFloat()
        const val TWO_PI_FLOAT = (PI * 2.0).toFloat()

        fun normalizeAngle(angle: Float): Float {
            var value = angle % TWO_PI_FLOAT
            if (value > PI_FLOAT) value -= TWO_PI_FLOAT
            if (value < -PI_FLOAT) value += TWO_PI_FLOAT
            return value
        }

        fun clampSymmetric(value: Float): Float {
            if (!value.isFinite()) return 0f
            return value.coerceIn(-1f, 1f)
        }

        fun clampUnit(value: Float): Float {
            if (!value.isFinite()) return 0f
            return value.coerceIn(0f, 1f)
        }
    }
}
