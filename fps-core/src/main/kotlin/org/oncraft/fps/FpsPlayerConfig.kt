package org.oncraft.fps

import org.oncraft.physics.jolt.Vec3

/**
 * Tunables for the first-person character and arena.
 *
 * [gravity] must match the gravity used by the owning [FpsWorld]; the world
 * constructs Jolt with the same value.
 */
data class FpsPlayerConfig(
    val radius: Float = 0.35f,
    val halfHeight: Float = 0.55f,
    val eyeHeight: Float = 1.62f,
    val walkSpeed: Float = 4.5f,
    val sprintSpeed: Float = 7f,
    val crouchSpeed: Float = 2.2f,
    val groundAcceleration: Float = 40f,
    val airAcceleration: Float = 8f,
    val groundFriction: Float = 30f,
    val jumpSpeed: Float = 5.2f,
    val gravity: Vec3 = Vec3(0f, -18f, 0f),
    val maxPitchRadians: Float = 1.45f,
    val mouseSensitivity: Float = 0.0025f,
    val fovRadians: Float = Math.toRadians(70.0).toFloat(),
    val maxHealth: Int = 100,
) {
    init {
        require(radius.isFinite() && radius > 0f) { "radius must be finite and positive" }
        require(halfHeight.isFinite() && halfHeight >= 0f) {
            "halfHeight must be finite and non-negative"
        }
        require(eyeHeight.isFinite() && eyeHeight > 0f) { "eyeHeight must be finite and positive" }
        require(walkSpeed.isFinite() && walkSpeed > 0f) { "walkSpeed must be finite and positive" }
        require(sprintSpeed >= walkSpeed) { "sprintSpeed must be at least walkSpeed" }
        require(crouchSpeed.isFinite() && crouchSpeed > 0f) {
            "crouchSpeed must be finite and positive"
        }
        require(groundAcceleration.isFinite() && groundAcceleration > 0f) {
            "groundAcceleration must be finite and positive"
        }
        require(airAcceleration.isFinite() && airAcceleration >= 0f) {
            "airAcceleration must be finite and non-negative"
        }
        require(groundFriction.isFinite() && groundFriction >= 0f) {
            "groundFriction must be finite and non-negative"
        }
        require(jumpSpeed.isFinite() && jumpSpeed >= 0f) {
            "jumpSpeed must be finite and non-negative"
        }
        require(gravity.y <= 0f) { "gravity must point down" }
        require(maxPitchRadians.isFinite() && maxPitchRadians > 0f) {
            "maxPitchRadians must be finite and positive"
        }
        require(mouseSensitivity.isFinite() && mouseSensitivity > 0f) {
            "mouseSensitivity must be finite and positive"
        }
        require(fovRadians.isFinite() && fovRadians > 0f) { "fovRadians must be finite and positive" }
        require(maxHealth > 0) { "maxHealth must be positive" }
    }

    /** Capsule centre height above the character's feet. */
    val centerHeight: Float get() = halfHeight + radius

    /** Eye offset from the capsule centre. */
    val eyeOffset: Float get() = eyeHeight - centerHeight
}
