package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeatherKeyframesTest {
    @Test
    fun `quality presets match source budgets`() {
        assertEquals(24, CloudQuality.LIGHT.steps)
        assertEquals(0.45f, CloudQuality.LIGHT.framebufferScale)
        assertEquals(48, CloudQuality.BALANCED.steps)
        assertEquals(0.60f, CloudQuality.BALANCED.framebufferScale)
        assertEquals(72, CloudQuality.DETAIL.steps)
        assertEquals(0.80f, CloudQuality.DETAIL.framebufferScale)
    }

    @Test
    fun `reset and six faces complete one pending bake`() {
        val keys = WeatherKeyframes()
        keys.reset(10f)
        assertEquals(0, keys.currentIndex)
        assertEquals(0, keys.nextIndex)
        assertEquals(1, keys.bakeIndex)
        assertEquals(0f, keys.blend)
        val faces = List(6) { keys.nextFace(10f) }
        assertEquals(listOf(0, 1, 2, 3, 4, 5), faces)
        assertNull(keys.nextFace(10f))
        keys.advance(10.002f)
        assertEquals(0, keys.currentIndex)
        assertEquals(1, keys.nextIndex)
        assertEquals(2, keys.bakeIndex)
    }

    @Test
    fun `time is stable and blend stays bounded`() {
        val keys = WeatherKeyframes()
        keys.reset(0f)
        repeat(6) { keys.nextFace(0f) }
        keys.advance(0.002f)
        val before = keys.blend
        keys.advance(0.002f)
        assertEquals(before, keys.blend)
        var time = 0f
        repeat(1000) {
            time += 0.0001f
            keys.nextFace(time)
            keys.advance(time)
            assertTrue(keys.blend in 0f..1f)
        }
    }

    @Test
    fun `seeking backwards resets instead of negative blend`() {
        val keys = WeatherKeyframes()
        keys.reset(5f)
        keys.advance(6f)
        keys.advance(4f)
        assertEquals(0f, keys.blend)
        assertEquals(0, keys.currentIndex)
        assertEquals(0, keys.nextIndex)
        assertEquals(1, keys.bakeIndex)
    }
}
