package org.oncraft.editor.preview

import java.util.Locale
import org.oncraft.scene.model.SceneVector3

/**
 * Deterministic orbit camera for the headless scene preview.
 *
 * The camera looks at [target] from [distance] metres, rotated by [yawDeg]
 * around the vertical axis and tilted by [pitchDeg]. Pitch and distance are
 * clamped on construction and on every mutation so a control gesture can never
 * produce a camera the preview process rejects or that flips upside down.
 *
 * [cliArgument] is the exact `--camera <x>,<y>,<z>,<yawDeg>,<pitchDeg>` value
 * expected by `oncraft-scene-preview`. It always uses a dot decimal separator
 * and three fractional digits, independent of the machine locale.
 */
data class PreviewCamera(
    val target: SceneVector3 = DEFAULT_TARGET,
    val distance: Float = DEFAULT_DISTANCE,
    val yawDeg: Float = DEFAULT_YAW_DEG,
    val pitchDeg: Float = DEFAULT_PITCH_DEG,
) {
    /**
     * Clamped copy. Non-finite values fall back to deterministic defaults so a
     * malformed gesture or imported value can never reach the CLI string.
     */
    val clamp: PreviewCamera
        get() = copy(
            target = if (target.isFinite()) target else DEFAULT_TARGET,
            distance = if (distance.isFinite()) {
                distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
            } else {
                DEFAULT_DISTANCE
            },
            yawDeg = normalizeYaw(yawDeg),
            pitchDeg = if (pitchDeg.isFinite()) {
                pitchDeg.coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
            } else {
                DEFAULT_PITCH_DEG
            },
        )

    /** `x,y,z,yawDeg,pitchDeg` with three decimal places in the root locale. */
    val cliArgument: String
        get() {
            val camera = clamp
            return String.format(
                Locale.ROOT,
                "%.3f,%.3f,%.3f,%.3f,%.3f",
                camera.target.x,
                camera.target.y,
                camera.target.z,
                camera.yawDeg,
                camera.pitchDeg,
            )
        }

    /** Orbit by a yaw/pitch delta in degrees. Pitch and yaw are clamped. */
    fun orbit(deltaYawDeg: Float, deltaPitchDeg: Float): PreviewCamera = copy(
        yawDeg = normalizeYaw(yawDeg + deltaYawDeg),
        pitchDeg = (pitchDeg + deltaPitchDeg).coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG),
    ).clamp

    /** Multiply the orbit distance; [factor] &lt; 1 zooms in, &gt; 1 zooms out. */
    fun zoomBy(factor: Float): PreviewCamera {
        val safeFactor = if (factor.isFinite()) factor.coerceIn(0.1f, 10f) else 1f
        return copy(distance = distance * safeFactor).clamp
    }

    fun withDistance(value: Float): PreviewCamera = copy(distance = value).clamp

    companion object {
        const val MIN_DISTANCE: Float = 2f
        const val MAX_DISTANCE: Float = 8192f
        const val MIN_PITCH_DEG: Float = -85f
        const val MAX_PITCH_DEG: Float = 85f
        const val DEFAULT_DISTANCE: Float = 96f
        const val DEFAULT_YAW_DEG: Float = 45f
        const val DEFAULT_PITCH_DEG: Float = 28f
        val DEFAULT_TARGET: SceneVector3 = SceneVector3.ZERO

        val DEFAULT: PreviewCamera = PreviewCamera()

        /** Pixels of drag that rotate the camera by one degree. */
        const val DRAG_DEGREES_PER_PIXEL: Float = 0.35f

        /** Normalize into (-180, 180]. */
        fun normalizeYaw(value: Float): Float {
            if (!value.isFinite()) return 0f
            var yaw = value % 360f
            if (yaw <= -180f) yaw += 360f
            if (yaw > 180f) yaw -= 360f
            return yaw
        }
    }
}
