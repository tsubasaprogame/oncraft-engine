package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudShaderSourceTest {
    private fun source(name: String) = requireNotNull(javaClass.classLoader.getResource("render/$name")).readText()

    @Test
    fun `noise and weather bakes use native GLSL 330`() {
        listOf("cloud-noise.frag", "cloud-weather.frag").forEach { name ->
            val shader = source(name)
            assertTrue(shader.startsWith("#version 330 core"), name)
            assertTrue(shader.contains("gl_FragCoord"), name)
        }
        assertTrue(source("cloud-noise.frag").contains("worleyFbm"))
        assertTrue(source("cloud-weather.frag").contains("weatherField"))
    }

    @Test
    fun `raymarch preserves bounded volumetric source formulas`() {
        val shader = source("cloud.frag")
        assertTrue(shader.startsWith("#version 330 core"))
        assertTrue(Regex("uniform\\s+(highp\\s+)?sampler3D\\s+uCloudNoise").containsMatchIn(shader))
        assertTrue(shader.contains("textureLod(uCloudNoise"))
        assertTrue(shader.contains("i < 128"))
        assertTrue(shader.contains("uCloudBottom = 1.008"))
        assertTrue(shader.contains("uCloudTop = 1.033"))
        assertTrue(shader.contains("phaseHG"))
        assertTrue(shader.contains("powder"))
        assertTrue(shader.contains("uCloudSilver"))
        assertFalse(Regex("uniform\\s+sampler2D\\s+uWeatherMap").containsMatchIn(shader))
        assertFalse(shader.contains("WebM", ignoreCase = true))
        assertFalse(shader.contains("sampler2D video", ignoreCase = true))
    }

    @Test
    fun `composite uses source color and transmittance`() {
        val shader = source("cloud-composite.frag")
        assertTrue(shader.startsWith("#version 330 core"))
        assertTrue(shader.contains("uCloud"))
        assertTrue(shader.contains("premultiplied"))
    }
}
