package org.oncraft.fps

/**
 * One tick of first-person input.
 *
 * Axes are in `-1..1`: [moveZ] is forward, [moveX] is strafe-right. Look
 * deltas are raw mouse counts; [FpsPlayerConfig.mouseSensitivity] converts
 * them to radians. Network adapters should call [clamped] before storing the
 * value.
 */
data class FpsInput(
    val moveX: Float = 0f,
    val moveZ: Float = 0f,
    val jump: Boolean = false,
    val sprint: Boolean = false,
    val crouch: Boolean = false,
    val lookYawDelta: Float = 0f,
    val lookPitchDelta: Float = 0f,
    val fire: Boolean = false,
    val reload: Boolean = false,
    val reset: Boolean = false,
) {
    fun clamped(): FpsInput = copy(
        moveX = moveX.coerceIn(-1f, 1f),
        moveZ = moveZ.coerceIn(-1f, 1f),
        lookYawDelta = lookYawDelta.coerceIn(-MAX_LOOK_DELTA, MAX_LOOK_DELTA),
        lookPitchDelta = lookPitchDelta.coerceIn(-MAX_LOOK_DELTA, MAX_LOOK_DELTA),
    )

    companion object {
        const val MAX_LOOK_DELTA: Float = 1_000f
    }
}
