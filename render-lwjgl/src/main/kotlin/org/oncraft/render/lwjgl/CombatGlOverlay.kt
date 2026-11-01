package org.oncraft.render.lwjgl

import org.joml.Vector2f
import org.joml.Vector3f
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
import kotlin.math.sin

class CombatGlOverlay : Closeable {
    private val program = createProgram()
    private val vao = glGenVertexArrays()
    private val vbo = glGenBuffers()
    private val viewportLocation = glGetUniformLocation(program, "uViewport")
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

    fun draw(
        model: CombatPresentation,
        camera: OrbitCamera,
        target: Vector3f,
        width: Int,
        height: Int,
    ) {
        if (width <= 0 || height <= 0) return
        val batch = VertexBatch()
        model.rangeRings.forEach { ring ->
            drawRangeRing(batch, ring, camera, target, width, height)
        }
        model.beams.forEach { beam ->
            val from = project(beam.from, camera, target, width, height)
            val to = project(beam.to, camera, target, width, height)
            if (from != null && to != null) {
                line(batch, from.x, from.y, to.x, to.y, 3f, beam.color)
            }
        }
        model.ships.forEach { ship ->
            project(ship.position, camera, target, width, height)?.let { screen ->
                drawShipStatus(batch, ship, screen)
            }
        }
        model.targetMarkers.forEach { marker ->
            project(marker.position, camera, target, width, height)?.let { screen ->
                drawTargetMarker(batch, marker, screen)
            }
        }
        drawSlotPips(batch, model.slotPips, width, height)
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

    private fun drawRangeRing(
        batch: VertexBatch,
        ring: CombatRangeRingPresentation,
        camera: OrbitCamera,
        target: Vector3f,
        width: Int,
        height: Int,
    ) {
        val radius = ring.radius.coerceAtLeast(0f)
        for (segment in 0 until RING_SEGMENTS) {
            val firstAngle = segment.toDouble() * Math.PI * 2.0 / RING_SEGMENTS
            val secondAngle = (segment + 1).toDouble() * Math.PI * 2.0 / RING_SEGMENTS
            val first = project(
                ring.center.x + cos(firstAngle).toFloat() * radius,
                ring.center.y + sin(firstAngle).toFloat() * radius,
                camera,
                target,
                width,
                height,
            )
            val second = project(
                ring.center.x + cos(secondAngle).toFloat() * radius,
                ring.center.y + sin(secondAngle).toFloat() * radius,
                camera,
                target,
                width,
                height,
            )
            if (first != null && second != null) {
                line(batch, first.x, first.y, second.x, second.y, 1.5f, ring.color)
            }
        }
    }

    private fun drawShipStatus(batch: VertexBatch, ship: CombatShipPresentation, screen: Vector2f) {
        val x = screen.x - 28f
        val y = screen.y - 43f
        rect(batch, x, y, 56f, 6f, STATUS_BACKGROUND)
        rect(batch, x + 1f, y + 1f, 54f * ship.hpFraction, 4f, HP_COLOR)
        val protection = ship.shieldReductionPercent.coerceIn(0, 100) / 100f
        rect(batch, x + 1f, y + 8f, 54f * protection, 2f, PROTECTION_COLOR)
    }

    private fun drawTargetMarker(
        batch: VertexBatch,
        marker: CombatTargetMarkerPresentation,
        screen: Vector2f,
    ) {
        screenCircle(batch, screen.x, screen.y, 25f, marker.color)
        val totalWidth = marker.digits.sumOf { numberWidth(it.slotIndex) + DIGIT_GAP } - DIGIT_GAP
        var x = screen.x - totalWidth / 2f
        marker.digits.forEach { digit ->
            drawNumber(batch, digit.slotIndex, x, screen.y + 29f, digit.color)
            x += numberWidth(digit.slotIndex) + DIGIT_GAP
        }
    }

    private fun drawSlotPips(batch: VertexBatch, pips: List<CombatSlotPipPresentation>, width: Int, height: Int) {
        if (pips.isEmpty()) return
        val totalWidth = pips.size * (PIP_WIDTH + PIP_GAP) - PIP_GAP
        val left = (width - totalWidth) / 2f
        val top = height - 44f
        pips.forEach { pip ->
            val x = left + pip.ordinal * (PIP_WIDTH + PIP_GAP)
            rect(batch, x, top, PIP_WIDTH, PIP_HEIGHT, PIP_BACKGROUND)
            rectOutline(batch, x, top, PIP_WIDTH, PIP_HEIGHT, pip.color)
            pip.targetColor?.let { rect(batch, x + 3f, top + 3f, PIP_WIDTH - 6f, 2f, it) }
            drawNumber(
                batch,
                pip.slotIndex,
                x + (PIP_WIDTH - numberWidth(pip.slotIndex)) / 2f,
                top + 9f,
                pip.color,
            )
        }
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

    private fun screenCircle(batch: VertexBatch, x: Float, y: Float, radius: Float, color: CombatRgba) {
        for (segment in 0 until MARKER_SEGMENTS) {
            val firstAngle = segment.toDouble() * Math.PI * 2.0 / MARKER_SEGMENTS
            val secondAngle = (segment + 1).toDouble() * Math.PI * 2.0 / MARKER_SEGMENTS
            line(
                batch,
                x + cos(firstAngle).toFloat() * radius,
                y + sin(firstAngle).toFloat() * radius,
                x + cos(secondAngle).toFloat() * radius,
                y + sin(secondAngle).toFloat() * radius,
                1.5f,
                color,
            )
        }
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

    private fun project(
        point: org.oncraft.render.api.RenderPoint,
        camera: OrbitCamera,
        target: Vector3f,
        width: Int,
        height: Int,
    ) = project(point.x, point.y, camera, target, width, height)

    private fun project(
        x: Float,
        y: Float,
        camera: OrbitCamera,
        target: Vector3f,
        width: Int,
        height: Int,
    ) = camera.worldToScreen(
        Vector3f(x / SceneGeometry.WORLD_SCALE, SceneGeometry.SHIP_HEIGHT, -y / SceneGeometry.WORLD_SCALE),
        width,
        height,
        target,
    )

    private class VertexBatch {
        var values = FloatArray(6 * 256)
            private set
        var size = 0
            private set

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
        const val RING_SEGMENTS = 64
        const val MARKER_SEGMENTS = 24
        const val PIP_WIDTH = 30f
        const val PIP_HEIGHT = 30f
        const val PIP_GAP = 8f
        const val DIGIT_WIDTH = 10
        const val DIGIT_HEIGHT = 18f
        const val DIGIT_INTRA_GAP = 4
        const val DIGIT_GAP = 8
        val STATUS_BACKGROUND = CombatRgba(0.06f, 0.08f, 0.12f, 0.85f)
        val PIP_BACKGROUND = CombatRgba(0.06f, 0.08f, 0.12f, 0.9f)
        val HP_COLOR = CombatRgba(0.25f, 0.9f, 0.35f, 0.95f)
        val PROTECTION_COLOR = CombatRgba(0.2f, 0.65f, 1f, 0.9f)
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
            requireNotNull(CombatGlOverlay::class.java.classLoader.getResourceAsStream(path)) {
                "Missing render resource: $path"
            }.bufferedReader().use { it.readText() }
    }
}
