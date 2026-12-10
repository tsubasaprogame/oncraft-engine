package org.oncraft.race.rules

/** Two-dimensional world position on the XZ plane, in metres. */
data class DriverPoint(
    val x: Float,
    val z: Float,
) {
    init {
        require(x.isFinite() && z.isFinite()) { "Driver point must be finite" }
    }
}

/**
 * Input produced by [WaypointDriver]. All values are finite and clamped:
 * `throttle`/`steer` in `-1..1`, `brake` in `0..1`.
 */
data class DriverInput(
    val throttle: Float = 0f,
    val steer: Float = 0f,
    val brake: Float = 0f,
    val handbrake: Boolean = false,
) {
    init {
        require(throttle.isFinite() && throttle in -1f..1f) {
            "Driver throttle must be finite and in -1..1"
        }
        require(steer.isFinite() && steer in -1f..1f) {
            "Driver steer must be finite and in -1..1"
        }
        require(brake.isFinite() && brake in 0f..1f) {
            "Driver brake must be finite and in 0..1"
        }
    }

    companion object {
        val IDLE = DriverInput()
    }
}

/**
 * Observation consumed by [WaypointDriver].
 *
 * `headingRadians = 0` points along world +Z and positive angles turn towards world +X, matching
 * the Jolt race car's local +Z forward and positive yaw. [speed] is the unsigned speed in m/s.
 */
data class DriverObservation(
    val position: DriverPoint,
    val headingRadians: Float,
    val speed: Float,
    val target: DriverPoint,
    /** Optional checkpoint after [target]; used for a small corner-cutting look-ahead. */
    val nextTarget: DriverPoint? = null,
) {
    init {
        require(headingRadians.isFinite()) { "Driver heading must be finite" }
        require(speed.isFinite() && speed >= 0f) { "Driver speed must be finite and non-negative" }
    }
}

/** Fixed tuning values for [WaypointDriver]. */
data class WaypointDriverConfig(
    val steerGain: Float = 1.8f,
    val maxSpeed: Float = 20f,
    val minSpeed: Float = 4f,
    val sharpAngleRadians: Float = 0.5f,
    val slowAngleRadians: Float = 1.4f,
    val throttleGain: Float = 0.12f,
    val brakeGain: Float = 0.10f,
    val lookAheadDistance: Float = 14f,
    val lookAheadBlend: Float = 0.5f,
    val behindAngleRadians: Float = 2f,
    val stuckSpeedThreshold: Float = 1f,
    val stuckTicks: Int = 45,
    val reverseTicks: Int = 30,
    val reverseThrottle: Float = 0.6f,
    val handbrakeSpeedFraction: Float = 0.85f,
) {
    init {
        require(steerGain.isFinite() && steerGain > 0f) { "steerGain must be finite and positive" }
        require(maxSpeed.isFinite() && maxSpeed > 0f) { "maxSpeed must be finite and positive" }
        require(minSpeed.isFinite() && minSpeed >= 0f) { "minSpeed must be finite and non-negative" }
        require(minSpeed <= maxSpeed) { "minSpeed must not exceed maxSpeed" }
        require(
            sharpAngleRadians.isFinite() &&
                sharpAngleRadians >= 0f &&
                sharpAngleRadians <= PI_FLOAT,
        ) {
            "sharpAngleRadians must be finite and in 0..PI"
        }
        require(
            slowAngleRadians.isFinite() &&
                slowAngleRadians >= sharpAngleRadians &&
                slowAngleRadians <= PI_FLOAT,
        ) {
            "slowAngleRadians must be finite and between sharpAngleRadians and PI"
        }
        require(throttleGain.isFinite() && throttleGain > 0f) {
            "throttleGain must be finite and positive"
        }
        require(brakeGain.isFinite() && brakeGain > 0f) { "brakeGain must be finite and positive" }
        require(lookAheadDistance.isFinite() && lookAheadDistance > 0f) {
            "lookAheadDistance must be finite and positive"
        }
        require(lookAheadBlend.isFinite() && lookAheadBlend in 0f..1f) {
            "lookAheadBlend must be finite and in 0..1"
        }
        require(behindAngleRadians.isFinite() && behindAngleRadians in 0f..PI_FLOAT) {
            "behindAngleRadians must be finite and in 0..PI"
        }
        require(stuckSpeedThreshold.isFinite() && stuckSpeedThreshold >= 0f) {
            "stuckSpeedThreshold must be finite and non-negative"
        }
        require(stuckTicks >= 1) { "stuckTicks must be at least 1" }
        require(reverseTicks >= 1) { "reverseTicks must be at least 1" }
        require(reverseThrottle.isFinite() && reverseThrottle in 0f..1f) {
            "reverseThrottle must be finite and in 0..1"
        }
        require(handbrakeSpeedFraction.isFinite() && handbrakeSpeedFraction in 0f..1f) {
            "handbrakeSpeedFraction must be finite and in 0..1"
        }
    }

    private companion object {
        const val PI_FLOAT = Math.PI.toFloat()
    }
}
