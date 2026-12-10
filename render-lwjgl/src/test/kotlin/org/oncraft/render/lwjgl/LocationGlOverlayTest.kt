package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MAJOR
import org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MINOR
import org.lwjgl.glfw.GLFW.GLFW_FALSE
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_CORE_PROFILE
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_PROFILE
import org.lwjgl.glfw.GLFW.GLFW_VISIBLE
import org.lwjgl.glfw.GLFW.glfwCreateWindow
import org.lwjgl.glfw.GLFW.glfwDefaultWindowHints
import org.lwjgl.glfw.GLFW.glfwDestroyWindow
import org.lwjgl.glfw.GLFW.glfwInit
import org.lwjgl.glfw.GLFW.glfwMakeContextCurrent
import org.lwjgl.glfw.GLFW.glfwTerminate
import org.lwjgl.glfw.GLFW.glfwWindowHint
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL33C.GL_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_BUFFER_SIZE
import org.lwjgl.opengl.GL33C.GL_COLOR_BUFFER_BIT
import org.lwjgl.opengl.GL33C.GL_NO_ERROR
import org.lwjgl.opengl.GL33C.GL_RGBA
import org.lwjgl.opengl.GL33C.GL_UNSIGNED_BYTE
import org.lwjgl.opengl.GL33C.glBindBuffer
import org.lwjgl.opengl.GL33C.glClear
import org.lwjgl.opengl.GL33C.glClearColor
import org.lwjgl.opengl.GL33C.glGetBufferParameteri
import org.lwjgl.opengl.GL33C.glGetError
import org.lwjgl.opengl.GL33C.glIsBuffer
import org.lwjgl.opengl.GL33C.glIsProgram
import org.lwjgl.opengl.GL33C.glIsVertexArray
import org.lwjgl.opengl.GL33C.glReadPixels
import org.lwjgl.opengl.GL33C.glViewport
import org.lwjgl.system.MemoryUtil
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.nio.FloatBuffer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LocationGlOverlayTest {
    @Test
    fun `all location modes render through one reusable overlay`() = withGlOverlay { overlay ->
        RenderLocationKind.entries.forEach { kind ->
            overlay.draw(model(kind), WIDTH, HEIGHT)
        }
        overlay.draw(model(RenderLocationKind.PLANET), WIDTH, HEIGHT)
    }

    @Test
    fun `vertex batch and upload storage retain high water capacity with exact uploads`() = withGlOverlay { overlay ->
        assertTrue(
            LocationGlOverlay::class.java.declaredFields.any { it.name == "batch" },
            "Overlay must retain its vertex batch between frames",
        )
        overlay.draw(model(RenderLocationKind.PLANET), WIDTH, HEIGHT)
        val batch = field(overlay, "batch")
        val largeValues = field(batch, "values")
        val largeSize = field(batch, "size") as Int
        val largeUpload = field(overlay, "uploadBuffer") as FloatBuffer
        val largeUploadCapacity = largeUpload.capacity()

        overlay.draw(model(RenderLocationKind.FACILITY, facilityCount = 1), WIDTH, HEIGHT)
        val smallSize = field(batch, "size") as Int
        assertTrue(smallSize in 1 until largeSize)
        assertSame(batch, field(overlay, "batch"))
        assertSame(largeValues, field(batch, "values"))
        assertSame(largeUpload, field(overlay, "uploadBuffer"))
        assertEquals(largeUploadCapacity, largeUpload.capacity())
        assertEquals(smallSize, largeUpload.limit())
        glBindBuffer(GL_ARRAY_BUFFER, field(overlay, "vbo") as Int)
        assertEquals(smallSize * Float.SIZE_BYTES, glGetBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_SIZE))

        overlay.draw(model(RenderLocationKind.PLANET), WIDTH, HEIGHT)
        assertSame(batch, field(overlay, "batch"))
        assertSame(largeValues, field(batch, "values"))
        assertSame(largeUpload, field(overlay, "uploadBuffer"))
        assertEquals(largeUploadCapacity, largeUpload.capacity())
    }

    @Test
    fun `planet and facility draw non background pixels and close deletes GL resources`() = withGlOverlay { overlay ->
        listOf(RenderLocationKind.PLANET, RenderLocationKind.FACILITY).forEach { kind ->
            glClearColor(0f, 0f, 0f, 1f)
            glClear(GL_COLOR_BUFFER_BIT)
            overlay.draw(model(kind), WIDTH, HEIGHT)
            assertNonBackgroundPixels()
        }

        val vbo = field(overlay, "vbo") as Int
        val vao = field(overlay, "vao") as Int
        val program = field(overlay, "program") as Int
        overlay.close()
        assertFalse(glIsBuffer(vbo))
        assertFalse(glIsVertexArray(vao))
        assertFalse(glIsProgram(program))
    }

    private fun withGlOverlay(block: (LocationGlOverlay) -> Unit) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(WIDTH, HEIGHT, "location-overlay-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            glViewport(0, 0, WIDTH, HEIGHT)
            LocationGlOverlay().use(block)
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun assertNonBackgroundPixels() {
        val pixels = MemoryUtil.memAlloc(WIDTH * HEIGHT * 4)
        try {
            glReadPixels(0, 0, WIDTH, HEIGHT, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            assertEquals(GL_NO_ERROR, glGetError())
            val changedPixels = (0 until WIDTH * HEIGHT).count { index ->
                val offset = index * 4
                (0 until 3).any { channel -> pixels.get(offset + channel).toInt() != 0 }
            }
            assertTrue(changedPixels > 0, "Overlay draw must change the cleared framebuffer")
        } finally {
            MemoryUtil.memFree(pixels)
        }
    }

    private fun field(target: Any, name: String): Any =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun model(kind: RenderLocationKind, facilityCount: Int = 9): LocationPresentation {
        val facilities = (1..facilityCount).map { index ->
            RenderFacility("facility-$index", "Facility $index", "DOCK")
        }
        return LocationPresentation(
            RenderSnapshot(
                sequence = 1,
                tick = 190,
                systemId = "sol",
                worldPhase = RenderWorldPhase.PLANNING,
                ships = emptyList(),
                bodies = emptyList(),
                location = RenderLocation(
                    kind = kind,
                    systemId = "sol",
                    planetId = "planet",
                    facilityId = if (kind == RenderLocationKind.FACILITY) "facility-$facilityCount" else null,
                    facilities = facilities,
                    pendingLanding = if (kind == RenderLocationKind.SPACE) {
                        RenderLanding("planet", 100)
                    } else {
                        null
                    },
                ),
            ),
        )
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
    }
}
