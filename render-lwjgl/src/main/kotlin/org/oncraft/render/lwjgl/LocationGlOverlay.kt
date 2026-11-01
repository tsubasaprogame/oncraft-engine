package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL33C.GL_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_BLEND
import org.lwjgl.opengl.GL33C.GL_COMPILE_STATUS
import org.lwjgl.opengl.GL33C.GL_DEPTH_TEST
import org.lwjgl.opengl.GL33C.GL_DYNAMIC_DRAW
import org.lwjgl.opengl.GL33C.GL_FALSE
import org.lwjgl.opengl.GL33C.GL_FLOAT
import org.lwjgl.opengl.GL33C.GL_FRAGMENT_SHADER
import org.lwjgl.opengl.GL33C.GL_LINK_STATUS
import org.lwjgl.opengl.GL33C.GL_ONE_MINUS_SRC_ALPHA
import org.lwjgl.opengl.GL33C.GL_SRC_ALPHA
import org.lwjgl.opengl.GL33C.GL_TRIANGLES
import org.lwjgl.opengl.GL33C.GL_VERTEX_SHADER
import org.lwjgl.opengl.GL33C.glAttachShader
import org.lwjgl.opengl.GL33C.glBindBuffer
import org.lwjgl.opengl.GL33C.glBindVertexArray
import org.lwjgl.opengl.GL33C.glBlendFunc
import org.lwjgl.opengl.GL33C.glBufferData
import org.lwjgl.opengl.GL33C.glCompileShader
import org.lwjgl.opengl.GL33C.glCreateProgram
import org.lwjgl.opengl.GL33C.glCreateShader
import org.lwjgl.opengl.GL33C.glDeleteBuffers
import org.lwjgl.opengl.GL33C.glDeleteProgram
import org.lwjgl.opengl.GL33C.glDeleteShader
import org.lwjgl.opengl.GL33C.glDeleteVertexArrays
import org.lwjgl.opengl.GL33C.glDisable
import org.lwjgl.opengl.GL33C.glDrawArrays
import org.lwjgl.opengl.GL33C.glEnable
import org.lwjgl.opengl.GL33C.glEnableVertexAttribArray
import org.lwjgl.opengl.GL33C.glGenBuffers
import org.lwjgl.opengl.GL33C.glGenVertexArrays
import org.lwjgl.opengl.GL33C.glGetProgramInfoLog
import org.lwjgl.opengl.GL33C.glGetProgrami
import org.lwjgl.opengl.GL33C.glGetShaderInfoLog
import org.lwjgl.opengl.GL33C.glGetShaderi
import org.lwjgl.opengl.GL33C.glGetUniformLocation
import org.lwjgl.opengl.GL33C.glLinkProgram
import org.lwjgl.opengl.GL33C.glShaderSource
import org.lwjgl.opengl.GL33C.glUniform2f
import org.lwjgl.opengl.GL33C.glUseProgram
import org.lwjgl.opengl.GL33C.glVertexAttribPointer
import org.lwjgl.system.MemoryUtil
import java.io.Closeable
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class LocationGlOverlay : Closeable {
    private val program = createProgram()
    private val vao = glGenVertexArrays()
    private val vbo = glGenBuffers()
    private val viewportLocation = glGetUniformLocation(program, "uViewport")
    private val batch = VertexBatch()
    private var uploadBuffer = MemoryUtil.memAllocFloat(6 * 256)
    private var closed = false

    init {
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 0L)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(1, 4, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 2L * Float.SIZE_BYTES)
        glEnableVertexAttribArray(1)
        glBindVertexArray(0)
    }

    fun draw(model: LocationPresentation, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        batch.clear()
        model.landingProgress?.let { progress ->
            val barWidth = min(width - 32f, 360f).coerceAtLeast(0f)
            val left = (width - barWidth) / 2f
            rect(batch, left, 22f, barWidth, 8f, PROGRESS_BACKGROUND)
            rect(batch, left + 1f, 23f, (barWidth - 2f) * progress.coerceIn(0, 90) / 90f, 6f, PROGRESS_COLOR)
        }
        if (model.facilityPips.isNotEmpty()) {
            val radius = min(width, height) * 0.3f
            model.facilityPips.forEachIndexed { index, pip ->
                val angle = -Math.PI / 2.0 + index.toDouble() * Math.PI * 2.0 / model.facilityPips.size
                val x = if (model.facilityPips.size == 1) width / 2f else width / 2f + cos(angle).toFloat() * radius
                val y = if (model.facilityPips.size == 1) height / 2f else height / 2f + sin(angle).toFloat() * radius
                drawFacilityPip(batch, pip, x, y)
            }
        }
        if (batch.size == 0) return

        glUseProgram(program)
        glUniform2f(viewportLocation, width.toFloat(), height.toFloat())
        glDisable(GL_DEPTH_TEST)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        if (uploadBuffer.capacity() < batch.size) {
            MemoryUtil.memFree(uploadBuffer)
            uploadBuffer = MemoryUtil.memAllocFloat(batch.size)
        }
        val vertices = uploadBuffer.clear().put(batch.values, 0, batch.size).flip()
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_DYNAMIC_DRAW)
        glDrawArrays(GL_TRIANGLES, 0, batch.size / 6)
        glBindVertexArray(0)
        glDisable(GL_BLEND)
        glEnable(GL_DEPTH_TEST)
        glUseProgram(0)
    }

    override fun close() {
        if (closed) return
        closed = true
        MemoryUtil.memFree(uploadBuffer)
        glDeleteBuffers(vbo)
        glDeleteVertexArrays(vao)
        glDeleteProgram(program)
    }

    private fun drawFacilityPip(batch: VertexBatch, pip: LocationFacilityPip, centerX: Float, centerY: Float) {
        val left = centerX - PIP_SIZE / 2f
        val top = centerY - PIP_SIZE / 2f
        rect(batch, left, top, PIP_SIZE, PIP_SIZE, PIP_BACKGROUND)
        rectOutline(batch, left, top, PIP_SIZE, PIP_SIZE, PIP_COLOR)
        drawNumber(
            batch,
            pip.key,
            centerX - numberWidth(pip.key) / 2f,
            centerY - DIGIT_HEIGHT / 2f,
            PIP_COLOR,
        )
    }

    private fun drawNumber(batch: VertexBatch, number: Int, x: Float, y: Float, color: CombatRgba) {
        number.coerceAtLeast(0).toString().forEachIndexed { index, character ->
            val digit = character - '0'
            if (digit !in 0..9) return@forEachIndexed
            val pattern = DIGITS[digit]
            val digitX = x + index * (DIGIT_WIDTH + DIGIT_INTRA_GAP)
            val middle = y + DIGIT_HEIGHT / 2f
            if (pattern[0]) rect(batch, digitX + 2f, y, 6f, 2f, color)
            if (pattern[1]) rect(batch, digitX + 8f, y + 2f, 2f, 7f, color)
            if (pattern[2]) rect(batch, digitX + 8f, middle, 2f, 7f, color)
            if (pattern[3]) rect(batch, digitX + 2f, y + 16f, 6f, 2f, color)
            if (pattern[4]) rect(batch, digitX, middle, 2f, 7f, color)
            if (pattern[5]) rect(batch, digitX, y + 2f, 2f, 7f, color)
            if (pattern[6]) rect(batch, digitX + 2f, middle - 1f, 6f, 2f, color)
        }
    }

    private fun numberWidth(number: Int): Int {
        val count = number.coerceAtLeast(0).toString().length
        return count * DIGIT_WIDTH + (count - 1) * DIGIT_INTRA_GAP
    }

    private fun rectOutline(
        batch: VertexBatch,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        color: CombatRgba,
    ) {
        line(batch, x, y, x + width, y, 1.5f, color)
        line(batch, x + width, y, x + width, y + height, 1.5f, color)
        line(batch, x + width, y + height, x, y + height, 1.5f, color)
        line(batch, x, y + height, x, y, 1.5f, color)
    }

    private fun line(
        batch: VertexBatch,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        thickness: Float,
        color: CombatRgba,
    ) {
        val dx = x2 - x1
        val dy = y2 - y1
        val length = kotlin.math.hypot(dx, dy)
        if (length <= 0f) return
        val nx = -dy / length * thickness / 2f
        val ny = dx / length * thickness / 2f
        batch.vertex(x1 + nx, y1 + ny, color)
        batch.vertex(x1 - nx, y1 - ny, color)
        batch.vertex(x2 - nx, y2 - ny, color)
        batch.vertex(x1 + nx, y1 + ny, color)
        batch.vertex(x2 - nx, y2 - ny, color)
        batch.vertex(x2 + nx, y2 + ny, color)
    }

    private fun rect(
        batch: VertexBatch,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        color: CombatRgba,
    ) {
        if (width <= 0f || height <= 0f) return
        batch.vertex(x, y, color)
        batch.vertex(x + width, y, color)
        batch.vertex(x + width, y + height, color)
        batch.vertex(x, y, color)
        batch.vertex(x + width, y + height, color)
        batch.vertex(x, y + height, color)
    }

    private class VertexBatch {
        var values = FloatArray(6 * 256)
            private set
        var size = 0
            private set

        fun clear() {
            size = 0
        }

        fun vertex(x: Float, y: Float, color: CombatRgba) {
            ensureCapacity(size + 6)
            values[size++] = x
            values[size++] = y
            values[size++] = color.red
            values[size++] = color.green
            values[size++] = color.blue
            values[size++] = color.alpha
        }

        private fun ensureCapacity(required: Int) {
            if (required <= values.size) return
            var capacity = values.size
            while (capacity < required) capacity *= 2
            values = values.copyOf(capacity)
        }
    }

    private companion object {
        const val PIP_SIZE = 34f
        const val DIGIT_WIDTH = 10
        const val DIGIT_HEIGHT = 18f
        const val DIGIT_INTRA_GAP = 4
        val PROGRESS_BACKGROUND = CombatRgba(0.06f, 0.08f, 0.12f, 0.9f)
        val PROGRESS_COLOR = CombatRgba(0.15f, 0.85f, 1f, 0.95f)
        val PIP_BACKGROUND = CombatRgba(0.06f, 0.08f, 0.12f, 0.9f)
        val PIP_COLOR = CombatRgba(0.15f, 0.85f, 1f, 1f)
        val DIGITS = arrayOf(
            booleanArrayOf(true, true, true, true, true, true, false),
            booleanArrayOf(false, true, true, false, false, false, false),
            booleanArrayOf(true, true, false, true, true, false, true),
            booleanArrayOf(true, true, true, true, false, false, true),
            booleanArrayOf(false, true, true, false, false, true, true),
            booleanArrayOf(true, false, true, true, false, true, true),
            booleanArrayOf(true, false, true, true, true, true, true),
            booleanArrayOf(true, true, true, false, false, false, false),
            booleanArrayOf(true, true, true, true, true, true, true),
            booleanArrayOf(true, true, true, true, false, true, true),
        )

        fun createProgram(): Int {
            val vertex = compileShader(GL_VERTEX_SHADER, resourceText("render/overlay.vert"))
            val fragment = try {
                compileShader(GL_FRAGMENT_SHADER, resourceText("render/overlay.frag"))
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
                "Unable to link overlay shaders: $linkLog"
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
                "Unable to compile overlay shader: $log"
            }
            return shader
        }

        fun resourceText(path: String): String =
            requireNotNull(LocationGlOverlay::class.java.classLoader.getResourceAsStream(path)) {
                "Missing render resource: $path"
            }.bufferedReader().use { it.readText() }
    }
}
