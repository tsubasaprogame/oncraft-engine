package org.oncraft.render.api

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RenderLandingTimingTest {
    @Test
    fun `readiness and progress share the ninety tick boundary`() {
        assertEquals(90L, RenderLandingTiming.DURATION_TICKS)
        assertFalse(RenderLandingTiming.isReady(tick = 99, requestTick = 10))
        assertTrue(RenderLandingTiming.isReady(tick = 100, requestTick = 10))
        assertEquals(45, RenderLandingTiming.progressTicks(tick = 145, requestTick = 100))
        assertEquals(90, RenderLandingTiming.progressTicks(tick = 500, requestTick = 100))
    }
}
