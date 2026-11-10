package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL33C.GL_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_BLEND
import org.lwjgl.opengl.GL33C.GL_CLAMP_TO_EDGE
import org.lwjgl.opengl.GL33C.GL_COMPILE_STATUS
import org.lwjgl.opengl.GL33C.GL_DEPTH_TEST
import org.lwjgl.opengl.GL33C.GL_DYNAMIC_DRAW
import org.lwjgl.opengl.GL33C.GL_FALSE
import org.lwjgl.opengl.GL33C.GL_FLOAT
import org.lwjgl.opengl.GL33C.GL_FRAGMENT_SHADER
import org.lwjgl.opengl.GL33C.GL_LINEAR
import org.lwjgl.opengl.GL33C.GL_LINK_STATUS
import org.lwjgl.opengl.GL33C.GL_ONE_MINUS_SRC_ALPHA
import org.lwjgl.opengl.GL33C.GL_R8
import org.lwjgl.opengl.GL33C.GL_RED
import org.lwjgl.opengl.GL33C.GL_SCISSOR_TEST
import org.lwjgl.opengl.GL33C.GL_SRC_ALPHA
import org.lwjgl.opengl.GL33C.GL_TEXTURE0
import org.lwjgl.opengl.GL33C.GL_TEXTURE_2D
import org.lwjgl.opengl.GL33C.GL_TEXTURE_MAG_FILTER
import org.lwjgl.opengl.GL33C.GL_TEXTURE_MIN_FILTER
import org.lwjgl.opengl.GL33C.GL_TEXTURE_WRAP_S
import org.lwjgl.opengl.GL33C.GL_TEXTURE_WRAP_T
import org.lwjgl.opengl.GL33C.GL_TRIANGLES
import org.lwjgl.opengl.GL33C.GL_UNPACK_ALIGNMENT
import org.lwjgl.opengl.GL33C.GL_UNSIGNED_BYTE
import org.lwjgl.opengl.GL33C.GL_VERTEX_SHADER
import org.lwjgl.opengl.GL33C.glActiveTexture
import org.lwjgl.opengl.GL33C.glAttachShader
import org.lwjgl.opengl.GL33C.glBindBuffer
import org.lwjgl.opengl.GL33C.glBindTexture
import org.lwjgl.opengl.GL33C.glBindVertexArray
import org.lwjgl.opengl.GL33C.glBlendFunc
import org.lwjgl.opengl.GL33C.glBufferData
import org.lwjgl.opengl.GL33C.glCompileShader
import org.lwjgl.opengl.GL33C.glCreateProgram
import org.lwjgl.opengl.GL33C.glCreateShader
import org.lwjgl.opengl.GL33C.glDeleteBuffers
import org.lwjgl.opengl.GL33C.glDeleteProgram
import org.lwjgl.opengl.GL33C.glDeleteShader
import org.lwjgl.opengl.GL33C.glDeleteTextures
import org.lwjgl.opengl.GL33C.glDeleteVertexArrays
import org.lwjgl.opengl.GL33C.glDisable
import org.lwjgl.opengl.GL33C.glDrawArrays
import org.lwjgl.opengl.GL33C.glEnable
import org.lwjgl.opengl.GL33C.glEnableVertexAttribArray
import org.lwjgl.opengl.GL33C.glGenBuffers
import org.lwjgl.opengl.GL33C.glGenTextures
import org.lwjgl.opengl.GL33C.glGenVertexArrays
import org.lwjgl.opengl.GL33C.glGetProgramInfoLog
import org.lwjgl.opengl.GL33C.glGetProgrami
import org.lwjgl.opengl.GL33C.glGetShaderInfoLog
import org.lwjgl.opengl.GL33C.glGetShaderi
import org.lwjgl.opengl.GL33C.glGetUniformLocation
import org.lwjgl.opengl.GL33C.glLinkProgram
import org.lwjgl.opengl.GL33C.glPixelStorei
import org.lwjgl.opengl.GL33C.glScissor
import org.lwjgl.opengl.GL33C.glShaderSource
import org.lwjgl.opengl.GL33C.glTexImage2D
import org.lwjgl.opengl.GL33C.glTexParameteri
import org.lwjgl.opengl.GL33C.glUniform1i
import org.lwjgl.opengl.GL33C.glUniform2f
import org.lwjgl.opengl.GL33C.glUseProgram
import org.lwjgl.opengl.GL33C.glVertexAttribPointer
import org.lwjgl.system.MemoryUtil
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.roundToInt

internal interface InteractionGlResourceBackend {
    fun createProgram(vertexPath: String, fragmentPath: String): Int
    fun genVertexArray(): Int
    fun genBuffer(): Int
    fun genTexture(): Int
    fun loadFont(): StbFontAtlas
    fun allocateFloat(capacity: Int): FloatBuffer
    fun deleteProgram(program: Int)
    fun deleteVertexArray(vao: Int)
    fun deleteBuffer(buffer: Int)
    fun deleteTexture(texture: Int)
    fun freeFloat(buffer: FloatBuffer)
}

internal object DefaultInteractionGlResourceBackend : InteractionGlResourceBackend {
    override fun createProgram(vertexPath: String, fragmentPath: String): Int =
        InteractionGlOverlay.createProgram(vertexPath, fragmentPath)

    override fun genVertexArray(): Int = glGenVertexArrays()
    override fun genBuffer(): Int = glGenBuffers()
    override fun genTexture(): Int = glGenTextures()
    override fun loadFont(): StbFontAtlas = StbFontAtlas.load("/fonts/Canada1500-Regular.ttf")
    override fun allocateFloat(capacity: Int): FloatBuffer = MemoryUtil.memAllocFloat(capacity)
    override fun deleteProgram(program: Int) = glDeleteProgram(program)
    override fun deleteVertexArray(vao: Int) = glDeleteVertexArrays(vao)
    override fun deleteBuffer(buffer: Int) = glDeleteBuffers(buffer)
    override fun deleteTexture(texture: Int) = glDeleteTextures(texture)
    override fun freeFloat(buffer: FloatBuffer) = MemoryUtil.memFree(buffer)
}

class InteractionGlOverlay internal constructor(
    private val resources: InteractionGlResourceBackend,
) : Closeable {
    constructor() : this(DefaultInteractionGlResourceBackend)

    private var program = 0
    private var textProgram = 0
    private var vao = 0
    private var vbo = 0
    private var textVao = 0
    private var textVbo = 0
    private var texture = 0
    private var font: StbFontAtlas? = null
    private var viewportLocation = -1
    private var textViewportLocation = -1
    private var atlasLocation = -1
    private var contentScaleLocation = -1
    private var textContentScaleLocation = -1
    private var contentScaleX = 1f
    private var contentScaleY = 1f
    private val panelBatch = VertexBatch(6)
    private val textBatch = VertexBatch(8)
    private val textLayout = TextLayout()
    private var panelUploadBuffer: FloatBuffer? = null
    private var textUploadBuffer: FloatBuffer? = null
    private var closed = false

    init {
        try {
            program = resources.createProgram("render/interaction.vert", "render/overlay.frag")
            textProgram = resources.createProgram("render/text.vert", "render/text.frag")
            vao = resources.genVertexArray()
            vbo = resources.genBuffer()
            textVao = resources.genVertexArray()
            textVbo = resources.genBuffer()
            texture = resources.genTexture()
            val atlas = resources.loadFont().also { font = it }
            viewportLocation = glGetUniformLocation(program, "uViewport")
            textViewportLocation = glGetUniformLocation(textProgram, "uViewport")
            atlasLocation = glGetUniformLocation(textProgram, "uAtlas")
            contentScaleLocation = glGetUniformLocation(program, "uContentScale")
            textContentScaleLocation = glGetUniformLocation(textProgram, "uContentScale")
            panelUploadBuffer = resources.allocateFloat(6 * 256)
            textUploadBuffer = resources.allocateFloat(8 * 256)

            glBindVertexArray(vao)
            glBindBuffer(GL_ARRAY_BUFFER, vbo)
            vertexAttribute(0, 2, 6, 0)
            vertexAttribute(1, 4, 6, 2)
            glBindVertexArray(textVao)
            glBindBuffer(GL_ARRAY_BUFFER, textVbo)
            vertexAttribute(0, 2, 8, 0)
            vertexAttribute(1, 2, 8, 2)
            vertexAttribute(2, 4, 8, 4)
            glBindVertexArray(0)

            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, texture)
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
            glTexImage2D(
                GL_TEXTURE_2D,
                0,
                GL_R8,
                atlas.width,
                atlas.height,
                0,
                GL_RED,
                GL_UNSIGNED_BYTE,
                atlas.pixels,
            )
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glBindTexture(GL_TEXTURE_2D, 0)
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun draw(
        model: InteractionGlModel,
        palette: UiPalette,
        framebufferWidth: Int,
        framebufferHeight: Int,
        logicalWidth: Int = framebufferWidth,
        logicalHeight: Int = framebufferHeight,
    ): InteractionLayout {
        check(!closed) { "Interaction overlay is closed" }
        if (framebufferWidth <= 0 || framebufferHeight <= 0 || logicalWidth <= 0 || logicalHeight <= 0) {
            return InteractionLayout.measure(logicalWidth, logicalHeight, 0f, model.choices.size)
        }
        contentScaleX = framebufferWidth.toFloat() / logicalWidth
        contentScaleY = framebufferHeight.toFloat() / logicalHeight
        val bodyWidth = InteractionLayout.measure(
            logicalWidth,
            logicalHeight,
            0f,
            model.choices.size,
        ).body.width
        val textWidth = (bodyWidth - CONTENT_PADDING * 2f).coerceAtLeast(0f)
        val bodyText = layout(model.body, textWidth, BODY_SIZE)
        val subtitleText = layout(model.subtitle, textWidth, SECONDARY_SIZE)
        val bodyContentHeight = CONTENT_PADDING + subtitleText.height + 8f + bodyText.height + CONTENT_PADDING
        val layout = InteractionLayout.measure(
            logicalWidth,
            logicalHeight,
            bodyContentHeight,
            model.choices.size,
            model.bodyScroll,
            model.choicesScroll,
            model.activityNavigation,
        )

        glDisable(GL_DEPTH_TEST)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glDisable(GL_SCISSOR_TEST)
        drawPanels(model, palette, layout, framebufferWidth, framebufferHeight)
        drawTexts(model, palette, layout, bodyText, subtitleText, framebufferWidth, framebufferHeight)
        glDisable(GL_SCISSOR_TEST)
        glDisable(GL_BLEND)
        glEnable(GL_DEPTH_TEST)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glBindTexture(GL_TEXTURE_2D, 0)
        glBindVertexArray(0)
        glUseProgram(0)
        return layout
    }

    override fun close() {
        if (closed) return
        closed = true
        panelUploadBuffer?.let(resources::freeFloat)
        textUploadBuffer?.let(resources::freeFloat)
        panelUploadBuffer = null
        textUploadBuffer = null
        font?.close()
        font = null
        if (texture != 0) resources.deleteTexture(texture)
        if (vbo != 0) resources.deleteBuffer(vbo)
        if (textVbo != 0) resources.deleteBuffer(textVbo)
        if (vao != 0) resources.deleteVertexArray(vao)
        if (textVao != 0) resources.deleteVertexArray(textVao)
        if (program != 0) resources.deleteProgram(program)
        if (textProgram != 0) resources.deleteProgram(textProgram)
        texture = 0
        vbo = 0
        textVbo = 0
        vao = 0
        textVao = 0
        program = 0
        textProgram = 0
    }

    private fun drawPanels(
        model: InteractionGlModel,
        palette: UiPalette,
        layout: InteractionLayout,
        width: Int,
        height: Int,
    ) {
        panelBatch.clear()
        rect(0f, 0f, width.toFloat(), height.toFloat(), palette.window)
        rect(12f, 12f, width - 24f, height - 24f, palette.panel)
        outline(12f, 12f, width - 24f, height - 24f, palette.border)
        rect(layout.body.x, layout.body.y, layout.body.width, layout.body.height, palette.panelRaised)
        outline(layout.body.x, layout.body.y, layout.body.width, layout.body.height, palette.border)
        if (layout.summary.width > 0f && layout.summary.height > 0f) {
            rect(layout.summary.x, layout.summary.y, layout.summary.width, layout.summary.height, palette.panelRaised)
            outline(layout.summary.x, layout.summary.y, layout.summary.width, layout.summary.height, palette.border)
            rect(
                layout.summary.x + CONTENT_PADDING,
                layout.summary.y + CONTENT_PADDING,
                layout.summary.width - CONTENT_PADDING * 2f,
                88f,
                palette.choice,
            )
        }
        if (layout.choicesViewport.height > 0f) {
            rect(
                layout.choicesViewport.x,
                layout.choicesViewport.y,
                layout.choicesViewport.width,
                layout.choicesViewport.height,
                palette.panel,
            )
        }
        if (model.activityNavigation) {
            listOf(layout.previousActivityRect, layout.nextActivityRect).forEach { button ->
                rect(button.x, button.y, button.width, button.height, palette.choice)
                outline(button.x, button.y, button.width, button.height, palette.accent)
            }
        }
        drawBodyScrollbar(layout, palette)
        flushPanels(width, height)

        if (layout.choicesViewport.height <= 0f) return
        panelBatch.clear()
        model.choices.indices.forEach { index ->
            val choice = layout.choiceRects[index]
            val color = when (index) {
                model.hoveredChoiceIndex -> palette.choiceHover
                model.focusedChoiceIndex -> palette.choiceHover
                else -> palette.choice
            }
            rect(choice.x, choice.y, choice.width, choice.height, color)
            outline(
                choice.x,
                choice.y,
                choice.width,
                choice.height,
                if (index == model.focusedChoiceIndex) palette.focus else palette.border,
            )
        }
        drawChoicesScrollbar(layout, palette)
        withScissor(layout.choicesViewport, height) {
            flushPanels(width, height)
        }
    }

    private fun drawTexts(
        model: InteractionGlModel,
        palette: UiPalette,
        layout: InteractionLayout,
        bodyText: LaidOutText,
        subtitleText: LaidOutText,
        width: Int,
        height: Int,
    ) {
        val logicalWidth = (width / contentScaleX).roundToInt()
        drawText(layout(model.title, logicalWidth - 48f, 24f), 24f, 18f, palette.text, null, width, height)
        if (model.activityNavigation) {
            listOf("<" to layout.previousActivityRect, ">" to layout.nextActivityRect).forEach { (label, button) ->
                val arrow = layout(label, button.width, 24f)
                drawText(
                    arrow,
                    button.centerX - arrow.width / 2f,
                    button.y + 8f,
                    palette.accent,
                    null,
                    width,
                    height,
                )
            }
        } else if (logicalWidth >= 900) {
            val hint = layout(HEADER_HINT, 620f, 14f)
            drawText(hint, logicalWidth - hint.width - 24f, 26f, palette.textSecondary, null, width, height)
        } else {
            val status = layout(model.status, logicalWidth - 48f, 14f)
            drawText(status, logicalWidth - status.width - 24f, 26f, palette.accent, null, width, height)
        }

        val bodyOrigin = layout.body.x + CONTENT_PADDING
        val bodyY = layout.body.y + CONTENT_PADDING - layout.bodyScroll
        drawText(subtitleText, bodyOrigin, bodyY, palette.accent, layout.body, width, height)
        drawText(
            bodyText,
            bodyOrigin,
            bodyY + subtitleText.height + 8f,
            palette.text,
            layout.body,
            width,
            height,
        )

        if (layout.summary.width > 0f) {
            val summaryX = layout.summary.x + CONTENT_PADDING
            val summaryWidth = (layout.summary.width - CONTENT_PADDING * 2f).coerceAtLeast(0f)
            val marker = model.summaryTitle.take(1).uppercase().ifEmpty { "?" }
            val markerText = layout(marker, summaryWidth, 42f)
            drawText(
                markerText,
                layout.summary.centerX - markerText.width / 2f,
                layout.summary.y + 38f,
                palette.accent,
                layout.summary,
                width,
                height,
            )
            val summaryTitle = layout(model.summaryTitle, summaryWidth, 20f)
            drawText(
                summaryTitle,
                summaryX,
                layout.summary.y + 124f,
                palette.text,
                layout.summary,
                width,
                height,
            )
            val details = layout(model.summaryLines.joinToString("\n"), summaryWidth, 16f)
            drawText(
                details,
                summaryX,
                layout.summary.y + 128f + summaryTitle.height,
                palette.textSecondary,
                layout.summary,
                width,
                height,
            )
        }

        model.choices.forEachIndexed { index, choice ->
            val rect = layout.choiceRects[index]
            val clip = rect.intersect(layout.choicesViewport)
            if (clip.width <= 0f || clip.height <= 0f) return@forEachIndexed
            val choiceText = layout("${index + 1}. ${choice.text}", rect.width - 28f, BODY_SIZE)
            drawText(
                choiceText,
                rect.x + 14f,
                rect.y + (rect.height - BODY_SIZE * 1.45f) / 2f,
                if (choice.enabled) palette.text else palette.textSecondary,
                clip,
                width,
                height,
            )
        }
    }

    private fun drawBodyScrollbar(layout: InteractionLayout, palette: UiPalette) {
        if (layout.maxBodyScroll <= 0f || layout.body.height <= 0f) return
        val visible = (layout.body.height / (layout.body.height + layout.maxBodyScroll)).coerceIn(0.08f, 1f)
        val barHeight = layout.body.height * visible
        val travel = layout.body.height - barHeight
        val y = layout.body.y + travel * layout.bodyScroll / layout.maxBodyScroll
        rect(layout.body.right - 5f, y, 3f, barHeight, palette.accent)
    }

    private fun drawChoicesScrollbar(layout: InteractionLayout, palette: UiPalette) {
        if (layout.maxChoicesScroll <= 0f || layout.choicesViewport.height <= 0f) return
        val viewport = layout.choicesViewport
        val visible = (viewport.height / (viewport.height + layout.maxChoicesScroll)).coerceIn(0.08f, 1f)
        val barHeight = viewport.height * visible
        val travel = viewport.height - barHeight
        val y = viewport.y + travel * layout.choicesScroll / layout.maxChoicesScroll
        rect(viewport.right - 5f, y, 3f, barHeight, palette.accent)
    }

    private fun flushPanels(width: Int, height: Int) {
        if (panelBatch.size == 0) return
        glUseProgram(program)
        glUniform2f(viewportLocation, width.toFloat(), height.toFloat())
        glUniform2f(contentScaleLocation, contentScaleX, contentScaleY)
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        panelUploadBuffer = upload(panelBatch, requireNotNull(panelUploadBuffer))
        glDrawArrays(GL_TRIANGLES, 0, panelBatch.size / 6)
    }

    private fun drawText(
        text: LaidOutText,
        x: Float,
        y: Float,
        color: UiColor,
        clip: UiRect?,
        width: Int,
        height: Int,
    ) {
        textBatch.clear()
        text.glyphs.forEach { positioned ->
            val glyph = positioned.glyph
            if (!glyph.hasBitmap) return@forEach
            val left = x + positioned.x + glyph.xOffset
            val top = y + positioned.y + glyph.yOffset
            textVertex(left, top, glyph.u0, glyph.v0, color)
            textVertex(left + glyph.width, top, glyph.u1, glyph.v0, color)
            textVertex(left + glyph.width, top + glyph.height, glyph.u1, glyph.v1, color)
            textVertex(left, top, glyph.u0, glyph.v0, color)
            textVertex(left + glyph.width, top + glyph.height, glyph.u1, glyph.v1, color)
            textVertex(left, top + glyph.height, glyph.u0, glyph.v1, color)
        }
        if (textBatch.size == 0) return
        if (clip == null) {
            glDisable(GL_SCISSOR_TEST)
            flushText(width, height)
        } else {
            withScissor(clip, height) { flushText(width, height) }
        }
    }

    private fun flushText(width: Int, height: Int) {
        glUseProgram(textProgram)
        glUniform2f(textViewportLocation, width.toFloat(), height.toFloat())
        glUniform2f(textContentScaleLocation, contentScaleX, contentScaleY)
        glUniform1i(atlasLocation, 0)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, texture)
        glBindVertexArray(textVao)
        glBindBuffer(GL_ARRAY_BUFFER, textVbo)
        textUploadBuffer = upload(textBatch, requireNotNull(textUploadBuffer))
        glDrawArrays(GL_TRIANGLES, 0, textBatch.size / 8)
    }

    private fun upload(batch: VertexBatch, current: FloatBuffer): FloatBuffer {
        var target = current
        if (target.capacity() < batch.size) {
            resources.freeFloat(target)
            target = resources.allocateFloat(batch.size)
        }
        val vertices = target.clear().put(batch.values, 0, batch.size).flip()
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_DYNAMIC_DRAW)
        return target
    }

    private fun withScissor(rect: UiRect, framebufferHeight: Int, block: () -> Unit) {
        val x = (rect.x * contentScaleX).roundToInt()
        val y = (framebufferHeight - rect.bottom * contentScaleY).roundToInt()
        glEnable(GL_SCISSOR_TEST)
        glScissor(
            x,
            y,
            (rect.width * contentScaleX).roundToInt().coerceAtLeast(0),
            (rect.height * contentScaleY).roundToInt().coerceAtLeast(0),
        )
        try {
            block()
        } finally {
            glDisable(GL_SCISSOR_TEST)
        }
    }

    private fun rect(x: Float, y: Float, width: Float, height: Float, color: UiColor) {
        if (width <= 0f || height <= 0f) return
        panelVertex(x, y, color)
        panelVertex(x + width, y, color)
        panelVertex(x + width, y + height, color)
        panelVertex(x, y, color)
        panelVertex(x + width, y + height, color)
        panelVertex(x, y + height, color)
    }

    private fun outline(x: Float, y: Float, width: Float, height: Float, color: UiColor) {
        rect(x, y, width, 1.5f, color)
        rect(x, y + height - 1.5f, width, 1.5f, color)
        rect(x, y, 1.5f, height, color)
        rect(x + width - 1.5f, y, 1.5f, height, color)
    }

    private fun panelVertex(x: Float, y: Float, color: UiColor) {
        panelBatch.vertex(x, y, color.red, color.green, color.blue, color.alpha)
    }

    private fun textVertex(x: Float, y: Float, u: Float, v: Float, color: UiColor) {
        textBatch.vertex(x, y, u, v, color.red, color.green, color.blue, color.alpha)
    }

    private fun layout(text: String, width: Float, size: Float): LaidOutText =
        textLayout.layout(text, width.coerceAtLeast(0f), requireNotNull(font), size)

    private fun UiRect.intersect(other: UiRect): UiRect {
        val left = maxOf(x, other.x)
        val top = maxOf(y, other.y)
        val right = minOf(right, other.right)
        val bottom = minOf(bottom, other.bottom)
        return UiRect(left, top, (right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f))
    }

    private class VertexBatch(private val stride: Int) {
        var values = FloatArray(stride * 256)
            private set
        var size = 0
            private set

        fun clear() {
            size = 0
        }

        fun vertex(vararg values: Float) {
            require(values.size == stride)
            ensureCapacity(size + stride)
            values.forEach { value -> this.values[size++] = value }
        }

        private fun ensureCapacity(required: Int) {
            if (required <= values.size) return
            var capacity = values.size
            while (capacity < required) capacity *= 2
            values = values.copyOf(capacity)
        }
    }

    internal companion object {
        const val CONTENT_PADDING = 16f
        const val BODY_SIZE = 18f
        const val SECONDARY_SIZE = 16f
        const val HEADER_HINT = "F2 тема   Tab диалог/задания   Esc закрыть"

        fun vertexAttribute(index: Int, size: Int, stride: Int, offsetFloats: Int) {
            glVertexAttribPointer(
                index,
                size,
                GL_FLOAT,
                false,
                stride * Float.SIZE_BYTES,
                offsetFloats.toLong() * Float.SIZE_BYTES,
            )
            glEnableVertexAttribArray(index)
        }

        fun createProgram(vertexPath: String, fragmentPath: String): Int {
            val vertex = compileShader(GL_VERTEX_SHADER, resourceText(vertexPath))
            val fragment = try {
                compileShader(GL_FRAGMENT_SHADER, resourceText(fragmentPath))
            } catch (failure: Throwable) {
                glDeleteShader(vertex)
                throw failure
            }
            val linked = glCreateProgram()
            glAttachShader(linked, vertex)
            glAttachShader(linked, fragment)
            glLinkProgram(linked)
            val linkLog = glGetProgramInfoLog(linked)
            glDeleteShader(vertex)
            glDeleteShader(fragment)
            check(glGetProgrami(linked, GL_LINK_STATUS) != GL_FALSE) {
                glDeleteProgram(linked)
                "Unable to link interaction shaders: $linkLog"
            }
            return linked
        }

        fun compileShader(type: Int, source: String): Int {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            val log = glGetShaderInfoLog(shader)
            check(glGetShaderi(shader, GL_COMPILE_STATUS) != GL_FALSE) {
                glDeleteShader(shader)
                "Unable to compile interaction shader: $log"
            }
            return shader
        }

        fun resourceText(path: String): String =
            requireNotNull(InteractionGlOverlay::class.java.classLoader.getResourceAsStream(path)) {
                "Missing render resource: $path"
            }.bufferedReader().use { it.readText() }
    }
}
