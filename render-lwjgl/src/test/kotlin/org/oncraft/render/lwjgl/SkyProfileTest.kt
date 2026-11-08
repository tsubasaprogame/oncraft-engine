package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SkyProfileTest {
    @Test
    fun `default profile is complete and deterministic`() {
        val profile = SkyProfileLoader.default()
        assertEquals(1, profile.version)
        assertEquals(1337, profile.seed)
        assertEquals(3, profile.nebulaLayers.size)
        assertEquals(3, profile.starLayers.size)
        assertTrue(profile.galaxy.enabled)
        assertEquals(SkyQuality.HIGH, profile.quality)
    }

    @Test
    fun `custom colors layer motion and ranges are applied`() {
        val profile = SkyProfileLoader.load(
            """{"version":1,"seed":9,"palette":{"colors":{"core":"#ff0080"}},"nebulaLayers":[{"depth":9,"parallax":8,"rotationDegreesPerSecond":2.5}]}""".encodeToByteArray(),
        )
        assertEquals(9, profile.seed)
        assertEquals(8f, profile.nebulaLayers[0].depth)
        assertEquals(4f, profile.nebulaLayers[0].parallax)
        assertEquals(2.5f, profile.nebulaLayers[0].rotationDegreesPerSecond)
        assertEquals(0xFF0080, profile.palette.core)
    }

    @Test
    fun `omitted fields keep defaults and unknown fields are ignored`() {
        val profile = SkyProfileLoader.load(
            """{"version":1,"futureOption":true,"starIntensity":9,"animationSpeed":0}""".encodeToByteArray(),
        )
        assertEquals(2f, profile.starIntensity)
        assertEquals(0f, profile.animationSpeed)
        assertEquals(3, profile.nebulaLayers.size)
        assertEquals(SkyPalette.DEEP, profile.palette.name)
    }

    @Test
    fun `unsupported version and malformed colors fail clearly`() {
        assertFailsWith<IllegalArgumentException> {
            SkyProfileLoader.load("""{"version":2}""".encodeToByteArray())
        }
        assertFailsWith<IllegalArgumentException> {
            SkyProfileLoader.load("""{"version":1,"palette":{"colors":{"core":"red"}}}""".encodeToByteArray())
        }
    }
}
