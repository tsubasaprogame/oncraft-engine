package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertContentEquals

class EarthCaptureTest {
    @Test
    fun `OpenGL bottom up rows are flipped into PNG order`() {
        val source = ByteArray(2 * 2 * 4) { it.toByte() }
        val flipped = EarthCapture.flipRgbaRows(source, 2, 2)
        assertContentEquals(source.copyOfRange(8, 16) + source.copyOfRange(0, 8), flipped)
    }

    @Test
    fun `capture report distinguishes total rendered frames from measured window`() {
        val report = EarthCapture.report(
            width = 1920,
            height = 1080,
            frameTimesNanos = listOf(1_000_000L, 2_000_000L),
            renderedFrames = 180,
            renderer = "gpu",
            vendor = "vendor",
            glError = 0,
        )
        kotlin.test.assertEquals(180, report["renderedFrames"])
        kotlin.test.assertEquals(2, report["frames"])
        kotlin.test.assertEquals(666.6666666666666, report["averageFps"])
        kotlin.test.assertEquals(2.0, report["p95FrameMs"])
    }

    @Test
    fun `game capture waits for the first network snapshot`() {
        kotlin.test.assertFalse(EarthCapture.shouldRecord(preview = false, hasSnapshot = false))
        kotlin.test.assertTrue(EarthCapture.shouldRecord(preview = false, hasSnapshot = true))
        kotlin.test.assertTrue(EarthCapture.shouldRecord(preview = true, hasSnapshot = false))
    }
}
