package org.oncraft.editor.preview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.scene.model.SceneVector3

class PreviewCameraTest {

    @Test
    fun `default camera formats the exact frozen CLI contract`() {
        assertEquals("0.000,0.000,0.000,45.000,28.000", PreviewCamera.DEFAULT.cliArgument)
    }

    @Test
    fun `camera string is locale independent and scaled`() {
        val camera = PreviewCamera(
            target = SceneVector3(12.5, -3.25, 4.0),
            distance = 120f,
            yawDeg = 90f,
            pitchDeg = -15f,
        )
        assertEquals("12.500,-3.250,4.000,90.000,-15.000", camera.cliArgument)
    }

    @Test
    fun `pitch and distance are clamped`() {
        val high = PreviewCamera(distance = 99_999f, pitchDeg = 120f).clamp
        assertEquals(PreviewCamera.MAX_DISTANCE, high.distance)
        assertEquals(PreviewCamera.MAX_PITCH_DEG, high.pitchDeg)

        val low = PreviewCamera(distance = 0.1f, pitchDeg = -120f).clamp
        assertEquals(PreviewCamera.MIN_DISTANCE, low.distance)
        assertEquals(PreviewCamera.MIN_PITCH_DEG, low.pitchDeg)
    }

    @Test
    fun `orbit clamps pitch and normalizes yaw`() {
        val camera = PreviewCamera(yawDeg = 170f, pitchDeg = 80f)
        val orbited = camera.orbit(deltaYawDeg = 20f, deltaPitchDeg = 20f)
        assertEquals(-170f, orbited.yawDeg)
        assertEquals(PreviewCamera.MAX_PITCH_DEG, orbited.pitchDeg)

        assertEquals(180f, PreviewCamera.normalizeYaw(-180f))
        assertEquals(-179f, PreviewCamera.normalizeYaw(181f))
        assertEquals(0f, PreviewCamera.normalizeYaw(360f))
    }

    @Test
    fun `zoom multiplies distance and stays clamped`() {
        val zoomedIn = PreviewCamera(distance = 100f).zoomBy(0.5f)
        assertEquals(50f, zoomedIn.distance)

        val zoomedOut = PreviewCamera(distance = 100f).zoomBy(100f)
        assertEquals(1000f, zoomedOut.distance)

        assertEquals(
            PreviewCamera.MAX_DISTANCE,
            PreviewCamera(distance = PreviewCamera.MAX_DISTANCE).zoomBy(10f).distance,
        )
    }

    @Test
    fun `non finite values fall back to deterministic defaults`() {
        val clamped = PreviewCamera(
            target = SceneVector3(Double.NaN, 0.0, 0.0),
            distance = Float.NaN,
            yawDeg = Float.NaN,
            pitchDeg = Float.NaN,
        ).clamp

        assertEquals(SceneVector3.ZERO, clamped.target)
        assertEquals(PreviewCamera.DEFAULT_DISTANCE, clamped.distance)
        assertEquals(0f, clamped.yawDeg)
        assertEquals(PreviewCamera.DEFAULT_PITCH_DEG, clamped.pitchDeg)
        assertTrue(clamped.cliArgument.none { it == 'N' || it == 'a' })
    }
}
