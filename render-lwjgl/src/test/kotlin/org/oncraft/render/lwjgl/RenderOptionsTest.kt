package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RenderOptionsTest {
    @Test
    fun `vsync defaults to enabled and accepts an explicit false value`() {
        assertTrue(RenderOptions.vsyncEnabled(null))
        assertTrue(RenderOptions.vsyncEnabled("true"))
        assertFalse(RenderOptions.vsyncEnabled("false"))
    }

    @Test
    fun `invalid vsync value is rejected`() {
        assertFailsWith<IllegalArgumentException> { RenderOptions.vsyncEnabled("off") }
    }

    @Test
    fun `p95 safety limit is disabled by default and parsed from milliseconds`() {
        assertEquals(Long.MAX_VALUE, RenderOptions.p95LimitNanos(null))
        assertEquals(33_000_000L, RenderOptions.p95LimitNanos("33"))
    }

    @Test
    fun `non-positive p95 safety limit is rejected`() {
        assertFailsWith<IllegalArgumentException> { RenderOptions.p95LimitNanos("0") }
    }

    @Test
    fun `sky defaults are finite and independently configurable`() {
        val values = mapOf(
            "oncraft.render.sky" to "false",
            "oncraft.render.skyBrightness" to "1.4",
            "oncraft.render.skySaturation" to "0.8",
        )
        val options = RenderOptions.sky(values::get)
        assertFalse(options.skyEnabled)
        assertEquals(1.4f, options.brightness)
        assertEquals(0.8f, options.saturation)
        assertEquals(SkyOptions(), RenderOptions.sky { null })
    }

    @Test
    fun `sky rejects non finite and out of range values`() {
        listOf("NaN", "Infinity", "-1", "3.1").forEach { raw ->
            assertFailsWith<IllegalArgumentException> {
                RenderOptions.sky { if (it == "oncraft.render.skyBrightness") raw else null }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.sky { if (it == "oncraft.render.sky") "off" else null }
        }
    }

    @Test
    fun `sky accepts exact bounds and rejects values beyond them`() {
        val bounds = listOf(
            listOf("oncraft.render.skyBrightness", "0", "3", "3.01"),
            listOf("oncraft.render.skySaturation", "0", "2", "2.01"),
        )
        for ((name, lower, upper, tooHigh) in bounds) {
            RenderOptions.sky { if (it == name) lower else null }
            RenderOptions.sky { if (it == name) upper else null }
            assertFailsWith<IllegalArgumentException> {
                RenderOptions.sky { if (it == name) "-0.01" else null }
            }
            assertFailsWith<IllegalArgumentException> {
                RenderOptions.sky { if (it == name) tooHigh else null }
            }
        }
    }
}
