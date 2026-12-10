package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EarthLightingTest {
    @Test
    fun `night amount has smooth monotonic terminator`() {
        assertEquals(0f, EarthLighting.nightAmount(1f))
        assertEquals(1f, EarthLighting.nightAmount(-1f))
        val values = listOf(0.3f, 0.18f, 0.03f, -0.12f, -0.3f).map(EarthLighting::nightAmount)
        assertTrue(values.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(EarthLighting.nightAmount(0.03f) in 0.01f..0.99f)
    }

    @Test
    fun `night texture is scalar and modulates warm light`() {
        val source = requireNotNull(javaClass.classLoader.getResource("render/model.frag"))
            .readText()
        assertTrue(Regex("texture\\s*\\(\\s*uNight[^;]*\\.r").containsMatchIn(source))
        assertTrue(source.contains("uNightWarm"))
        assertTrue(source.contains("uNightAmount"))
        assertTrue(source.contains("#version 330 core"))
    }
}
