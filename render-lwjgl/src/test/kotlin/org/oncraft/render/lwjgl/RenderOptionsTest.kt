package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RenderOptionsTest {
    @Test
    fun `vsync defaults to enabled and accepts an explicit false value`() {
        // Act and Assert
        assertTrue(RenderOptions.vsyncEnabled(null))
        assertTrue(RenderOptions.vsyncEnabled("true"))
        assertFalse(RenderOptions.vsyncEnabled("false"))
    }

    @Test
    fun `invalid vsync value is rejected`() {
        // Act and Assert
        assertFailsWith<IllegalArgumentException> { RenderOptions.vsyncEnabled("off") }
    }

    @Test
    fun `p95 safety limit is disabled by default and parsed from milliseconds`() {
        // Act and Assert
        assertEquals(Long.MAX_VALUE, RenderOptions.p95LimitNanos(null))
        assertEquals(33_000_000L, RenderOptions.p95LimitNanos("33"))
    }

    @Test
    fun `non-positive p95 safety limit is rejected`() {
        // Act and Assert
        assertFailsWith<IllegalArgumentException> { RenderOptions.p95LimitNanos("0") }
    }

    @Test
    fun `starfield defaults are finite and independently configurable`() {
        val values = mapOf(
            "oncraft.render.stars" to "false",
            "oncraft.render.sky" to "true",
            "oncraft.render.starBrightness" to "1.4",
            "oncraft.render.starSaturation" to "0.8",
            "oncraft.render.starGlow" to "0.2",
            "oncraft.render.starParallax" to "12",
        )
        val options = RenderOptions.starfield(values::get)
        assertFalse(options.starsEnabled)
        assertTrue(options.skyEnabled)
        assertEquals(1.4f, options.brightness)
        assertEquals(0.8f, options.saturation)
        assertEquals(0.2f, options.glow)
        assertEquals(12f, options.parallaxGain)
        assertEquals(StarfieldOptions(), RenderOptions.starfield { null })
        assertEquals(0.05f, StarfieldOptions().parallaxGain)
        assertEquals(0.05f, RenderOptions.starfield { null }.parallaxGain)
    }

    @Test
    fun `starfield rejects non finite and out of range values`() {
        listOf("NaN", "Infinity", "-1", "3.1").forEach { raw ->
            assertFailsWith<IllegalArgumentException> {
                RenderOptions.starfield { if (it == "oncraft.render.starBrightness") raw else null }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.starfield { if (it == "oncraft.render.stars") "off" else null }
        }
    }

    @Test
    fun `starfield accepts exact bounds and rejects values beyond them`() {
        val bounds = listOf(
            listOf("oncraft.render.starBrightness", "0", "3", "3.01"),
            listOf("oncraft.render.starSaturation", "0", "2", "2.01"),
            listOf("oncraft.render.starGlow", "0", "1", "1.01"),
            listOf("oncraft.render.starParallax", "0", "100", "100.01"),
        )
        for ((name, lower, upper, tooHigh) in bounds) {
            RenderOptions.starfield { if (it == name) lower else null }
            RenderOptions.starfield { if (it == name) upper else null }
            assertFailsWith<IllegalArgumentException> {
                RenderOptions.starfield { if (it == name) "-0.01" else null }
            }
            assertFailsWith<IllegalArgumentException> {
                RenderOptions.starfield { if (it == name) tooHigh else null }
            }
        }
    }

    @Test
    fun `earth preview uses the full hd acceptance window without benchmark`() {
        assertFalse(RenderOptions.fullHd(benchmark = false, earthPreview = false))
        assertTrue(RenderOptions.fullHd(benchmark = true, earthPreview = false))
        assertTrue(RenderOptions.fullHd(benchmark = false, earthPreview = true))
        assertTrue(RenderOptions.fullHd(benchmark = true, earthPreview = true))
    }

    @Test
    fun `earth options are opt in and parse capture sun and quality`() {
        val defaults = RenderOptions.earth { null }
        assertFalse(defaults.preview)
        assertEquals("day", defaults.sun)
        assertEquals(CloudQuality.BALANCED, defaults.cloudQuality)
        assertEquals(null, defaults.capture)
        val values = mapOf(
            "oncraft.render.earthPreview" to "true",
            "oncraft.render.earthSun" to "terminator",
            "oncraft.render.earthCapture" to "C:/tmp/earth.png",
            "oncraft.render.cloudQuality" to "light",
        )
        val options = RenderOptions.earth(values::get)
        assertTrue(options.preview)
        assertEquals("terminator", options.sun)
        assertEquals("C:/tmp/earth.png", options.capture)
        assertEquals(CloudQuality.LIGHT, options.cloudQuality)
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.earth { if (it == "oncraft.render.earthSun") "noon" else null }
        }
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.earth { if (it == "oncraft.render.cloudQuality") "potato" else null }
        }
    }
}
