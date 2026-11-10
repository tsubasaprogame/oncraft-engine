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
    fun `layered sky is the default and texture mode is the minimum preset`() {
        val defaults = RenderOptions.sky { null }
        assertEquals(SkyMode.LAYERED, defaults.mode)
        assertEquals(SkyQuality.HIGH, defaults.quality)
        assertEquals(null, defaults.profilePath)
        assertFalse(defaults.watchProfile)

        val values = mapOf(
            "oncraft.render.skyMode" to "texture",
            "oncraft.render.skyQuality" to "lite",
            "oncraft.render.skyProfile" to "C:/tmp/sky.json",
            "oncraft.render.skyWatch" to "true",
        )
        val custom = RenderOptions.sky(values::get)
        assertEquals(SkyMode.TEXTURE, custom.mode)
        assertEquals(SkyQuality.LITE, custom.quality)
        assertEquals("C:/tmp/sky.json", custom.profilePath)
        assertTrue(custom.watchProfile)
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.sky { if (it == "oncraft.render.skyMode") "procedural" else null }
        }
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.sky { if (it == "oncraft.render.skyMode") "cubic" else null }
        }
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.sky { if (it == "oncraft.render.skyQuality") "ultra" else null }
        }
    }

    @Test
    fun `layered mode parses case insensitively`() {
        val options = RenderOptions.sky { key ->
            if (key == "oncraft.render.skyMode") "layered" else null
        }
        assertEquals(SkyMode.LAYERED, options.mode)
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
