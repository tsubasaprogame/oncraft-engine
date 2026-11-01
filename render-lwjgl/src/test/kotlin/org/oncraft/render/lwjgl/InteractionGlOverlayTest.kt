package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
import org.lwjgl.opengl.GL33C.glIsTexture
import org.lwjgl.opengl.GL33C.glIsVertexArray
import org.lwjgl.opengl.GL33C.glReadPixels
import org.lwjgl.opengl.GL33C.glViewport
import org.lwjgl.system.MemoryUtil
import org.oncraft.render.api.RenderChoice
import java.nio.FloatBuffer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InteractionGlOverlayTest {
    @Test
    fun `dark and light themes draw Cyrillic text as non background pixels`() = withGlOverlay { overlay ->
        listOf(UiPalette.DARK, UiPalette.LIGHT).forEach { palette ->
            val cyrillic = drawAndRead(overlay, model(body = "А я Ё"), palette)
            val withoutBody = drawAndRead(overlay, model(body = ""), palette)

            assertTrue(cyrillic.countNonBackgroundPixels() > 100)
            assertFalse(
                cyrillic.contentEquals(withoutBody),
                "Cyrillic glyphs must alter the framebuffer independently of panels and headers",
            )
            assertTrue(field(overlay, "textBatch").let { field(it, "size") as Int } > 0)
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `scroll and resize redraw content clamp offsets and retain exact limit buffers`() = withGlOverlay { overlay ->
        val longModel = model(
            body = List(40) { index -> "Строка $index: длинный русский текст с Ё и я." }.joinToString("\n"),
            choices = List(16) { index -> RenderChoice("choice-$index", "Вариант ${index + 1}") },
        )
        overlay.draw(longModel, UiPalette.DARK, WIDTH, HEIGHT)
        val panelBatch = field(overlay, "panelBatch")
        val textBatch = field(overlay, "textBatch")
        val panelUpload = field(overlay, "panelUploadBuffer") as FloatBuffer
        val textUpload = field(overlay, "textUploadBuffer") as FloatBuffer
        val topPixels = readPixels(WIDTH, HEIGHT)

        val bottom = overlay.draw(
            longModel.copy(bodyScroll = Float.MAX_VALUE, choicesScroll = Float.MAX_VALUE),
            UiPalette.DARK,
            WIDTH,
            HEIGHT,
        )
        val bottomPixels = readPixels(WIDTH, HEIGHT)

        assertTrue(bottom.bodyScroll > 0f)
        assertEquals(bottom.maxBodyScroll, bottom.bodyScroll)
        assertTrue(bottom.choicesScroll > 0f)
        assertEquals(bottom.maxChoicesScroll, bottom.choicesScroll)
        assertFalse(topPixels.contentEquals(bottomPixels), "Scrolling must change visible glyphs")
        assertExactUpload(overlay, panelBatch, panelUpload, "vbo")
        assertExactUpload(overlay, textBatch, textUpload, "textVbo")

        glViewport(0, 0, NARROW_WIDTH, NARROW_HEIGHT)
        val resized = overlay.draw(
            longModel.copy(bodyScroll = Float.MAX_VALUE, choicesScroll = Float.MAX_VALUE),
            UiPalette.LIGHT,
            NARROW_WIDTH,
            NARROW_HEIGHT,
        )

        assertEquals(UiRect.Empty, resized.summary)
        assertTrue(resized.maxBodyScroll < bottom.maxBodyScroll || resized.body.height != bottom.body.height)
        assertSame(panelBatch, field(overlay, "panelBatch"))
        assertSame(textBatch, field(overlay, "textBatch"))
        assertSame(panelUpload, field(overlay, "panelUploadBuffer"))
        assertSame(textUpload, field(overlay, "textUploadBuffer"))
        assertExactUpload(overlay, panelBatch, panelUpload, "vbo")
        assertExactUpload(overlay, textBatch, textUpload, "textVbo")
        assertEquals(GL_NO_ERROR, glGetError())
    }

    @Test
    fun `close deletes textures programs VAOs VBOs and native atlas exactly once`() = withGlOverlay { overlay ->
        overlay.draw(model(), UiPalette.DARK, WIDTH, HEIGHT)
        val program = field(overlay, "program") as Int
        val textProgram = field(overlay, "textProgram") as Int
        val vao = field(overlay, "vao") as Int
        val textVao = field(overlay, "textVao") as Int
        val vbo = field(overlay, "vbo") as Int
        val textVbo = field(overlay, "textVbo") as Int
        val texture = field(overlay, "texture") as Int
        val font = field(overlay, "font") as StbFontAtlas

        overlay.close()
        overlay.close()

        assertFalse(glIsProgram(program))
        assertFalse(glIsProgram(textProgram))
        assertFalse(glIsVertexArray(vao))
        assertFalse(glIsVertexArray(textVao))
        assertFalse(glIsBuffer(vbo))
        assertFalse(glIsBuffer(textVbo))
        assertFalse(glIsTexture(texture))
        assertThrows<IllegalStateException> { font.glyph('Ё'.code) }
    }

    @Test
    fun `scale two keeps forty four logical choice pixels and eighty eight physical pixels`() = withGlOverlay(
        WIDTH * 2,
        HEIGHT * 2,
    ) { overlay ->
        val layout = overlay.draw(
            model().copy(focusedChoiceIndex = -1),
            UiPalette.DARK,
            WIDTH * 2,
            HEIGHT * 2,
            WIDTH,
            HEIGHT,
        )
        val choice = layout.choiceRects.first()
        val physicalX = (choice.centerX * 2f).toInt()
        val physicalY = (choice.y * 2f).toInt()

        assertEquals(44f, choice.height)
        assertColor(UiPalette.DARK.choice, readPixel(physicalX, physicalY + 84, WIDTH * 2, HEIGHT * 2))
        assertColor(UiPalette.DARK.panel, readPixel(physicalX, physicalY + 90, WIDTH * 2, HEIGHT * 2))
    }

    @Test
    fun `scale two doubles visible Cyrillic glyph dimensions`() {
        val single = cyrillicPixelBounds(1)
        val double = cyrillicPixelBounds(2)

        assertTrue(single.width > 0 && single.height > 0)
        assertTrue(double.width in single.width * 2 - 2..single.width * 2 + 2)
        assertTrue(double.height in single.height * 2 - 2..single.height * 2 + 2)
    }

    @Test
    fun `constructor failure releases every resource created before each failure stage`() {
        FailureStage.entries.forEach { stage ->
            val backend = TrackingBackend(stage)
            withFailedConstruction(backend) {
                assertEquals(if (stage == FailureStage.SHADER) 1 else 2, backend.programs.size)
                backend.programs.forEach { assertFalse(glIsProgram(it)) }
                backend.vertexArrays.forEach { assertFalse(glIsVertexArray(it)) }
                backend.buffers.forEach { assertFalse(glIsBuffer(it)) }
                backend.textures.forEach { assertFalse(glIsTexture(it)) }
                backend.fonts.forEach { font -> assertThrows<IllegalStateException> { font.glyph('А'.code) } }
                assertEquals(backend.nativeBuffers.toSet(), backend.freedNativeBuffers.toSet())
                if (stage != FailureStage.SHADER) {
                    assertEquals(2, backend.vertexArrays.size)
                    assertEquals(2, backend.buffers.size)
                    assertEquals(1, backend.textures.size)
                }
                if (stage == FailureStage.ALLOCATION) assertEquals(1, backend.nativeBuffers.size)
                assertEquals(GL_NO_ERROR, glGetError())
            }
        }
    }

    private enum class FailureStage { SHADER, FONT, ALLOCATION }

    private class TrackingBackend(private val failure: FailureStage) : InteractionGlResourceBackend {
        private val delegate = DefaultInteractionGlResourceBackend
        val programs = mutableListOf<Int>()
        val vertexArrays = mutableListOf<Int>()
        val buffers = mutableListOf<Int>()
        val textures = mutableListOf<Int>()
        val fonts = mutableListOf<StbFontAtlas>()
        val nativeBuffers = mutableListOf<FloatBuffer>()
        val freedNativeBuffers = mutableListOf<FloatBuffer>()

        override fun createProgram(vertexPath: String, fragmentPath: String): Int {
            if (failure == FailureStage.SHADER && programs.size == 1) error("Injected shader failure")
            return delegate.createProgram(vertexPath, fragmentPath).also(programs::add)
        }

        override fun genVertexArray(): Int = delegate.genVertexArray().also(vertexArrays::add)
        override fun genBuffer(): Int = delegate.genBuffer().also(buffers::add)
        override fun genTexture(): Int = delegate.genTexture().also(textures::add)

        override fun loadFont(): StbFontAtlas {
            if (failure == FailureStage.FONT) error("Injected font failure")
            return delegate.loadFont().also(fonts::add)
        }

        override fun allocateFloat(capacity: Int): FloatBuffer {
            if (failure == FailureStage.ALLOCATION && nativeBuffers.size == 1) error("Injected allocation failure")
            return delegate.allocateFloat(capacity).also(nativeBuffers::add)
        }

        override fun deleteProgram(program: Int) = delegate.deleteProgram(program)
        override fun deleteVertexArray(vao: Int) = delegate.deleteVertexArray(vao)
        override fun deleteBuffer(buffer: Int) = delegate.deleteBuffer(buffer)
        override fun deleteTexture(texture: Int) = delegate.deleteTexture(texture)

        override fun freeFloat(buffer: FloatBuffer) {
            freedNativeBuffers += buffer
            delegate.freeFloat(buffer)
        }
    }

    private fun withFailedConstruction(backend: TrackingBackend, assertions: () -> Unit) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(WIDTH, HEIGHT, "interaction-construction-failure-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            assertThrows<IllegalStateException> { InteractionGlOverlay(backend) }
            assertions()
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun withGlOverlay(
        framebufferWidth: Int = WIDTH,
        framebufferHeight: Int = HEIGHT,
        block: (InteractionGlOverlay) -> Unit,
    ) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(framebufferWidth, framebufferHeight, "interaction-overlay-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            glViewport(0, 0, framebufferWidth, framebufferHeight)
            InteractionGlOverlay().use(block)
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun drawAndRead(
        overlay: InteractionGlOverlay,
        model: InteractionGlModel,
        palette: UiPalette,
    ): ByteArray {
        overlay.draw(model, palette, WIDTH, HEIGHT)
        return readPixels(WIDTH, HEIGHT)
    }

    private fun readPixels(width: Int, height: Int): ByteArray {
        val pixels = MemoryUtil.memAlloc(width * height * 4)
        return try {
            glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            val bottomUp = ByteArray(width * height * 4).also { pixels.get(it) }
            ByteArray(bottomUp.size).also { topDown ->
                val stride = width * 4
                for (y in 0 until height) {
                    System.arraycopy(bottomUp, (height - y - 1) * stride, topDown, y * stride, stride)
                }
            }
        } finally {
            MemoryUtil.memFree(pixels)
        }
    }

    private data class PixelBounds(val width: Int, val height: Int)

    private fun cyrillicPixelBounds(scale: Int): PixelBounds {
        var result = PixelBounds(0, 0)
        withGlOverlay(WIDTH * scale, HEIGHT * scale) { overlay ->
            val blank = model(body = "А", choices = emptyList()).copy(
                title = "",
                subtitle = "",
                status = "",
                summaryTitle = "",
                summaryLines = emptyList(),
            )
            val layout = overlay.draw(blank, UiPalette.DARK, WIDTH * scale, HEIGHT * scale, WIDTH, HEIGHT)
            val pixels = readPixels(WIDTH * scale, HEIGHT * scale)
            val left = ((layout.body.x + 4f) * scale).toInt()
            val right = ((layout.body.x + 180f) * scale).toInt().coerceAtMost(WIDTH * scale - 1)
            val top = ((layout.body.y + 4f) * scale).toInt()
            val bottom = ((layout.body.y + 190f) * scale).toInt()
                .coerceAtMost(((layout.body.bottom - 4f) * scale).toInt())
            var minX = WIDTH * scale
            var minY = HEIGHT * scale
            var maxX = -1
            var maxY = -1
            for (y in top..bottom) {
                for (x in left..right) {
                    if (pixelChannels(pixels, WIDTH * scale, x, y) == colorChannels(UiPalette.DARK.panelRaised)) {
                        continue
                    }
                    minX = minOf(minX, x)
                    minY = minOf(minY, y)
                    maxX = maxOf(maxX, x)
                    maxY = maxOf(maxY, y)
                }
            }
            if (maxX >= 0) result = PixelBounds(maxX - minX + 1, maxY - minY + 1)
        }
        return result
    }

    private fun readPixel(x: Int, topLeftY: Int, framebufferWidth: Int, framebufferHeight: Int): List<Int> {
        val pixel = MemoryUtil.memAlloc(4)
        return try {
            glReadPixels(x, framebufferHeight - topLeftY - 1, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
            (0 until 3).map { pixel.get(it).toInt() and 0xFF }
        } finally {
            MemoryUtil.memFree(pixel)
        }
    }

    private fun pixelChannels(pixels: ByteArray, width: Int, x: Int, topLeftY: Int): List<Int> {
        val offset = (topLeftY * width + x) * 4
        return (0 until 3).map { pixels[offset + it].toInt() and 0xFF }
    }

    private fun colorChannels(color: UiColor): List<Int> = listOf(
        ((color.argb ushr 16) and 0xFF).toInt(),
        ((color.argb ushr 8) and 0xFF).toInt(),
        (color.argb and 0xFF).toInt(),
    )

    private fun assertColor(expected: UiColor, actual: List<Int>) {
        assertEquals(colorChannels(expected), actual)
    }

    private fun ByteArray.countNonBackgroundPixels(): Int = indices.step(4).count { offset ->
        (0 until 3).any { channel -> this[offset + channel].toInt() != 0 }
    }

    private fun assertExactUpload(overlay: InteractionGlOverlay, batch: Any, upload: FloatBuffer, vboName: String) {
        val size = field(batch, "size") as Int
        assertEquals(size, upload.limit())
        glBindBuffer(GL_ARRAY_BUFFER, field(overlay, vboName) as Int)
        assertEquals(size * Float.SIZE_BYTES, glGetBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_SIZE))
    }

    private fun field(target: Any, name: String): Any =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun model(
        body: String = "Основной текст диалога",
        choices: List<RenderChoice> = listOf(RenderChoice("next", "Продолжить")),
    ) = InteractionGlModel(
        title = "Планетарный hub",
        subtitle = "Собеседник",
        status = "Диалог",
        body = body,
        summaryTitle = "NPC",
        summaryLines = listOf("Станция", "Кредиты: 100", "Задание активно"),
        choices = choices,
        focusedChoiceIndex = 0,
    )

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val NARROW_WIDTH = 600
        const val NARROW_HEIGHT = 480
    }
}
