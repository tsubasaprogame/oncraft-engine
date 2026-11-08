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
        assertEquals(4, profile.layeredSky.layers.size)
        assertEquals(3, profile.layeredSky.stars.size)
        assertTrue(profile.layeredSky.galaxy.enabled)
        assertEquals(SkyQuality.HIGH, profile.quality)
    }

    @Test
    fun `custom colors layer motion and ranges are applied`() {
        val profile = SkyProfileLoader.load(
            """{"version":1,"seed":9,"palette":{"colors":{"core":"#ff0080"}},"layeredSky":{"layers":[{"depth":10,"rotationDegreesPerSecond":2.5}]}}""".encodeToByteArray(),
        )
        assertEquals(9, profile.seed)
        assertEquals(10f, profile.layeredSky.layers[0].depth)
        assertEquals(2.5f, profile.layeredSky.layers[0].rotationDegreesPerSecond)
        assertEquals(0xFF0080, profile.palette.core)
    }

    @Test
    fun `omitted fields keep defaults and unknown fields are ignored`() {
        val profile = SkyProfileLoader.load(
            """{"version":1,"futureOption":true,"starIntensity":9,"animationSpeed":0,"nebulaLayers":[],"starLayers":[],"galaxy":{"enabled":false}}""".encodeToByteArray(),
        )
        assertEquals(2f, profile.starIntensity)
        assertEquals(0f, profile.animationSpeed)
        assertEquals(4, profile.layeredSky.layers.size)
        assertTrue(profile.layeredSky.galaxy.enabled)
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

    @Test
    fun `layered profile is independent and sorted far to near`() {
        val profile = SkyProfileLoader.default()
        assertEquals(listOf(0, 1, 4, 2, 5, 6, 3, 7), layeredCompositionOrder(profile.layeredSky))
        assertEquals(12f, profile.layeredSky.layers[0].depth)
        assertEquals(LayeredBlend.ADDITIVE, profile.layeredSky.layers[1].blend)
        assertEquals(24f, profile.layeredSky.galaxy.depth)
        assertEquals(3, profile.layeredSky.stars.size)
    }

    @Test
    fun `layered rejects invalid blend depth and duplicate depths`() {
        val invalidProfiles = listOf(
            """{"version":1,"layeredSky":{"layers":[{"blend":"multiply"}]}}""",
            """{"version":1,"layeredSky":{"layers":[{"depth":0}]}}""",
            """{"version":1,"layeredSky":{"galaxy":{"depth":20}}}""",
            """{"version":1,"layeredSky":{"layers":[{"opacity":"bright"}]}}""",
        )
        for (json in invalidProfiles) {
            val error = assertFailsWith<IllegalArgumentException> {
                SkyProfileLoader.load(json.encodeToByteArray())
            }
            assertTrue(error.message!!.contains("layeredSky"), error.message)
        }
    }
}
