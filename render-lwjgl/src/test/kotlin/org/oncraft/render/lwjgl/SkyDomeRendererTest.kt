package org.oncraft.render.lwjgl

import org.joml.Matrix4f
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL33C.*
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import kotlin.test.*

class SkyDomeRendererTest {
    @Test
    fun `view forward points from eye to target`() {
        val eye = org.joml.Vector3f(14.112f, 17.5f, 20.630f)
        val view = Matrix4f().lookAt(eye, org.joml.Vector3f(0f), org.joml.Vector3f(0f, 1f, 0f))
        val expected = eye.negate(org.joml.Vector3f()).normalize()
        val actual = SkyDomeRenderer.viewForward(view)
        assertEquals(expected.x, actual.x, 0.0001f)
        assertEquals(expected.y, actual.y, 0.0001f)
        assertEquals(expected.z, actual.z, 0.0001f)
    }

    @Test
    fun `procedural sky works without textures and follows tick`() = withGl {
        SkyDomeRenderer.forTesting(null).use { sky ->
            val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
            sky.draw(Matrix4f(), projection, SkyOptions(), tick = 0)
            val initial = readPixels()
            assertTrue(initial.any { it.toInt() != 0 })
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(Matrix4f(), projection, SkyOptions(), tick = 3600)
            assertFalse(initial.contentEquals(readPixels()))
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `zero animation speed freezes every procedural layer`() = withGl {
        val frozen = SkyProfileLoader.default().copy(animationSpeed = 0f)
        SkyDomeRenderer.forTesting(null, profile = frozen).use { sky ->
            val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
            sky.draw(Matrix4f(), projection, SkyOptions(), tick = 0)
            val initial = readPixels()
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(Matrix4f(), projection, SkyOptions(), tick = 3600)
            assertContentEquals(initial, readPixels())
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `panorama is identical from different camera translations`() = withGl {
        SkyDomeRenderer.forTesting(rgba(), rgba(), rgba()).use { sky ->
            val options = SkyOptions(mode = SkyMode.TEXTURE)
            val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
            sky.draw(Matrix4f(), projection, options, tick = 120L)
            val first = readPixels()
            assertTrue(first.any { it.toInt() != 0 })
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            val moved = Matrix4f().lookAt(100f, 50f, -75f, 100f, 50f, -76f, 0f, 1f, 0f)
            sky.draw(moved, projection, options, tick = 120L)
            assertContentEquals(first, readPixels())
            assertTrue(glIsEnabled(GL_DEPTH_TEST))
            val vao = sky.vao
            val panorama = sky.texture
            val nebula0 = sky.nebulaTexture0
            val nebula1 = sky.nebulaTexture1
            val program = sky.program
            sky.close()
            assertFalse(glIsVertexArray(vao))
            assertFalse(glIsTexture(panorama))
            assertFalse(glIsTexture(nebula0))
            assertFalse(glIsTexture(nebula1))
            assertFalse(glIsProgram(program))
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `layered sky renders all five generated resources`() = withGl {
        val options = SkyOptions(mode = SkyMode.LAYERED)
        SkyDomeRenderer.fromResources(options).use { sky ->
            assertNotEquals(0, sky.texture)
            assertNotEquals(0, sky.nebulaTexture0)
            assertNotEquals(0, sky.nebulaTexture1)
            assertNotEquals(0, sky.nebulaTexture2)
            assertNotEquals(0, sky.galaxyTexture)
            sky.draw(Matrix4f(), Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f), options, tick = 30)
            assertEquals(GL_NO_ERROR, glGetError())
            assertTrue(readPixels().any { it.toInt() != 0 })
        }
    }

    @Test
    fun `layered stars never use camera angles or the old star entry point`() {
        val source = requireNotNull(javaClass.getResource("/render/sky.frag")).readText()
        val spatialStars = source.substringAfter("vec3 spatialStarLayer").substringBefore("vec4 textureNebulaLayer")
        assertFalse(spatialStars.contains("cameraAngles"))
        assertFalse(spatialStars.contains("uViewForward"))
        val layeredMain = source.substringAfter("vec3 layeredColor").substringBefore("void main")
        assertFalse(layeredMain.contains("spiralGalaxy("))
        assertFalse(layeredMain.contains(" starLayer("))
    }

    @Test
    fun `missing main emission makes layered rendering a safe no op`() = withGl {
        SkyDomeRenderer.forTesting(rgba(), null, rgba(), rgba(), rgba()).use { sky ->
            sky.draw(Matrix4f(), Matrix4f(), SkyOptions(mode = SkyMode.LAYERED))
            assertTrue(readPixels().all { it.toInt() == 0 })
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `layered depth parallax follows translation and zero strength disables it`() = withGl {
        val options = SkyOptions(mode = SkyMode.LAYERED)
        val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
        val moved = Matrix4f().lookAt(100f, 50f, -75f, 100f, 50f, -76f, 0f, 1f, 0f)
        SkyDomeRenderer.forTesting(rgba(), rgba(), rgba(), rgba(), rgba()).use { sky ->
            sky.draw(Matrix4f(), projection, options, tick = 30)
            val origin = readPixels()
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(moved, projection, options, tick = 30)
            assertFalse(origin.contentEquals(readPixels()))
        }
        val withoutParallax = SkyProfileLoader.default().copy(parallaxStrength = 0f)
        SkyDomeRenderer.forTesting(rgba(), rgba(), rgba(), rgba(), rgba(), profile = withoutParallax).use { sky ->
            sky.draw(Matrix4f(), projection, options, tick = 30)
            val origin = readPixels()
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(moved, projection, options, tick = 30)
            assertContentEquals(origin, readPixels())
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `zero animation speed freezes layered drift`() = withGl {
        val frozen = SkyProfileLoader.default().copy(animationSpeed = 0f)
        SkyDomeRenderer.forTesting(rgba(), rgba(), rgba(), rgba(), rgba(), profile = frozen).use { sky ->
            val options = SkyOptions(mode = SkyMode.LAYERED)
            val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
            sky.draw(Matrix4f(), projection, options, tick = 0)
            val initial = readPixels()
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(Matrix4f(), projection, options, tick = 3600)
            assertContentEquals(initial, readPixels())
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `nebula animation is deterministic and follows game ticks`() = withGl {
        SkyDomeRenderer.forTesting(rgba(), rgba(), rgba()).use { sky ->
            val options = SkyOptions(mode = SkyMode.TEXTURE)
            val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
            sky.draw(Matrix4f(), projection, options, tick = 0L)
            val initial = readPixels()
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(Matrix4f(), projection, options, tick = 3600L)
            val animated = readPixels()
            assertFalse(initial.contentEquals(animated))
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            sky.draw(Matrix4f(), projection, options, tick = 3600L)
            assertContentEquals(animated, readPixels())
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `construction restores the previously bound shader program`() = withGl {
        SkyDomeRenderer.forTesting(null).use { previous ->
            glUseProgram(previous.program)
            try {
                SkyDomeRenderer.forTesting(rgba()).use {
                    assertEquals(previous.program, glGetInteger(GL_CURRENT_PROGRAM))
                }
            } finally {
                glUseProgram(0)
            }
        }
    }

    @Test
    fun `draw restores the previously bound shader program`() = withGl {
        SkyDomeRenderer.forTesting(null).use { previous ->
            SkyDomeRenderer.forTesting(rgba()).use { sky ->
                glUseProgram(previous.program)
                try {
                    sky.draw(Matrix4f(), Matrix4f(), SkyOptions(mode = SkyMode.TEXTURE))
                    assertEquals(previous.program, glGetInteger(GL_CURRENT_PROGRAM))
                } finally {
                    glUseProgram(0)
                }
            }
        }
    }

    @Test
    fun `missing panorama and disabled sky are safe no ops in texture mode`() = withGl {
        SkyDomeRenderer.forTesting(null).use { sky ->
            sky.draw(Matrix4f(), Matrix4f(), SkyOptions(mode = SkyMode.TEXTURE))
            sky.draw(Matrix4f(), Matrix4f(), SkyOptions(mode = SkyMode.TEXTURE, skyEnabled = false))
            assertTrue(readPixels().all { it.toInt() == 0 })
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    private fun withGl(block: () -> Unit) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints(); glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3); glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(64, 64, "sky-test", 0L, 0L)
        if (window == 0L) glfwTerminate(); assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window); GL.createCapabilities()
            glViewport(0, 0, 64, 64); glEnable(GL_DEPTH_TEST); glClearColor(0f, 0f, 0f, 0f)
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            block()
        } finally { glfwDestroyWindow(window); glfwTerminate() }
    }

    private fun rgba(): ByteBuffer = MemoryUtil.memAlloc(16).apply {
        intArrayOf(255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 255, 255).forEach { put(it.toByte()) }
        flip()
    }

    private fun readPixels(): ByteArray {
        val pixels = MemoryUtil.memAlloc(64 * 64 * 4)
        return try {
            glReadPixels(0, 0, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            ByteArray(pixels.remaining()).apply { pixels.get(this) }
        } finally { MemoryUtil.memFree(pixels) }
    }
}
