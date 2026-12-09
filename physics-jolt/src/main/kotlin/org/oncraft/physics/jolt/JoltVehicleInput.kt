package org.oncraft.physics.jolt

/**
 * Driver input for a [JoltVehicle].
 *
 * @param throttle forward pedal in `-1..1`; negative values select reverse in the automatic
 *   transmission
 * @param steer steering in `-1..1`; positive values steer right
 * @param brake main brake pressure in `0..1`
 * @param handbrake hand brake pressure in `0..1`
 */
data class JoltVehicleInput(
    val throttle: Float = 0f,
    val steer: Float = 0f,
    val brake: Float = 0f,
    val handbrake: Float = 0f,
) {
    init {
        require(throttle.isFinite() && throttle in -1f..1f) {
            "Throttle must be finite and in -1..1"
        }
        require(steer.isFinite() && steer in -1f..1f) {
            "Steer must be finite and in -1..1"
        }
        require(brake.isFinite() && brake in 0f..1f) {
            "Brake must be finite and in 0..1"
        }
        require(handbrake.isFinite() && handbrake in 0f..1f) {
            "Handbrake must be finite and in 0..1"
        }
    }

    companion object {
        val IDLE = JoltVehicleInput()
    }
}
