package org.oncraft.render.lwjgl
import org.joml.Matrix4f
import org.joml.Vector3f
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL33C.*
import org.lwjgl.system.MemoryUtil
import kotlin.test.*
class StarfieldRendererTest {
    @Test
    fun `draws nonempty stars and releases resources exactly once`() = withGl {
        StarfieldRenderer(catalog("hip-1,90,0,100,2,0.65")).use { renderer ->
            glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT)
            val matrix = Matrix4f().perspective(Math.toRadians(60.0).toFloat(), 1f, 0.1f, 2_000f)
            renderer.draw(Vector3f(), matrix, StarfieldOptions(parallaxGain = 0f))
            assertNonBackgroundPixels()
            renderer.draw(Vector3f(1f, 0f, 0f), matrix, StarfieldOptions()); assertEquals(GL_NO_ERROR, glGetError())
            val ids = Triple(renderer.vao, renderer.vbo, renderer.program)
            renderer.close()
            assertFalse(glIsVertexArray(ids.first)); assertFalse(glIsBuffer(ids.second)); assertFalse(glIsProgram(ids.third))
        }
    }
    @Test
    fun `empty catalog and disabled layer are safe no ops`() = withGl {
        StarfieldRenderer(StarCatalog.load(null) { }).use { renderer ->
            renderer.draw(Vector3f(), Matrix4f(), StarfieldOptions())
            renderer.draw(Vector3f(), Matrix4f(), StarfieldOptions(starsEnabled = false))
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }
    @Test
    fun `faint stars keep stable coverage during subpixel camera motion`() = withGl {
        for (magnitude in listOf(2, 8)) {
            StarfieldRenderer(catalog("hip-1,90,0,100,$magnitude,0.65")).use { renderer ->
                val energies = (-40..40).map { step ->
                    glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
                    val matrix = Matrix4f()
                        .perspective(Math.toRadians(60.0).toFloat(), 1f, 0.1f, 2_000f)
                        .rotateY(step * 0.0005f)
                    renderer.draw(Vector3f(), matrix, StarfieldOptions(parallaxGain = 0f))
                    readRgbEnergy()
                }
                val minimum = energies.minOrNull() ?: 0L
                val maximum = energies.maxOrNull() ?: 0L
                assertTrue(minimum > 0L, "Star magnitude=$magnitude disappears during subpixel motion")
                assertTrue(
                    maximum.toDouble() / minimum < 1.25,
                    "Star magnitude=$magnitude changes energy by more than 25%: min=$minimum max=$maximum",
                )
            }
        }
    }
    private fun withGl(block: () -> Unit) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints(); glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3); glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(64, 64, "starfield-test", 0L, 0L)
        if (window == 0L) glfwTerminate(); assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window); GL.createCapabilities()
            glViewport(0, 0, 64, 64); glClearDepth(1.0); glClear(GL_DEPTH_BUFFER_BIT)
            block()
        } finally {
            glfwDestroyWindow(window); glfwTerminate()
        }
    }
    private fun catalog(row: String) = StarCatalog.load(
        ("id,ra_deg,dec_deg,parallax_mas,magnitude,color_index\n" + row).byteInputStream(),
    )
    private fun readRgbEnergy(): Long {
        val pixels = MemoryUtil.memAlloc(64 * 64 * 4)
        try {
            glReadPixels(0, 0, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            assertEquals(GL_NO_ERROR, glGetError())
            return (0 until 64 * 64).sumOf { index ->
                (0 until 3).sumOf { channel -> (pixels.get(index * 4 + channel).toInt() and 0xff).toLong() }
            }
        } finally { MemoryUtil.memFree(pixels) }
    }
    private fun assertNonBackgroundPixels() {
        val pixels = MemoryUtil.memAlloc(64 * 64 * 4)
        try {
            glReadPixels(0, 0, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, pixels); assertEquals(GL_NO_ERROR, glGetError())
            assertTrue((0 until 64 * 64).any { index ->
                (0 until 3).any { channel -> pixels.get(index * 4 + channel).toInt() != 0 }
            }, "Star draw must change the cleared framebuffer")
        } finally { MemoryUtil.memFree(pixels) }
    }
}
