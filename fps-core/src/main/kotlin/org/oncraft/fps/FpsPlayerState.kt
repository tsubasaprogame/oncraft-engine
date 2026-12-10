package org.oncraft.fps

import org.oncraft.physics.jolt.Vec3

/** Snapshot of the player's movement state. */
data class FpsPlayerState(
    val position: Vec3,
    val velocity: Vec3,
    val yaw: Float,
    val pitch: Float,
    val onGround: Boolean,
    val crouching: Boolean,
    val health: Int,
    val maxHealth: Int,
)

/** First-person camera derived from the player state. */
data class FpsCameraState(
    val eyePosition: Vec3,
    val yaw: Float,
    val pitch: Float,
    val fovRadians: Float,
) {
    /** Unit look direction. Yaw 0 looks along +Z; positive pitch looks up. */
    fun forward(): Vec3 {
        val cosPitch = kotlin.math.cos(pitch)
        return Vec3(
            kotlin.math.sin(yaw) * cosPitch,
            kotlin.math.sin(pitch),
            kotlin.math.cos(yaw) * cosPitch,
        )
    }
}
