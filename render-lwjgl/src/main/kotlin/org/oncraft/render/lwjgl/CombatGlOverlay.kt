package org.oncraft.render.lwjgl

import org.joml.Vector2f
import org.joml.Vector3f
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
import org.lwjgl.opengl.GL33C.glShaderSource
import org.lwjgl.opengl.GL33C.glTexImage2D
import org.lwjgl.opengl.GL33C.glTexParameteri
import org.lwjgl.opengl.GL33C.glUniform1i
import org.lwjgl.opengl.GL33C.glUniform2f
import org.lwjgl.opengl.GL33C.glUseProgram
import org.lwjgl.opengl.GL33C.glVertexAttribPointer
import org.lwjgl.system.MemoryUtil
import java.io.Closeable
import kotlin.math.cos
import kotlin.math.sin

class CombatGlOverlay : Closeable {
    private val program = createProgram()
    private val textProgram = createProgram("render/text.vert", "render/text.frag")
    private val vao = glGenVertexArrays()
    private val vbo = glGenBuffers()
    private val textVao = glGenVertexArrays()
    private val textVbo = glGenBuffers()
    private val texture = glGenTextures()
    private val font = StbFontAtlas.load("/fonts/Canada1500-Regular.ttf")
    private val viewportLocation = glGetUniformLocation(program, "uViewport")
    private val textViewportLocation = glGetUniformLocation(textProgram, "uViewport")
    private val textContentScaleLocation = glGetUniformLocation(textProgram, "uContentScale")
    private val atlasLocation = glGetUniformLocation(textProgram, "uAtlas")
    private var uploadBuffer = MemoryUtil.memAllocFloat(6 * 256)
    private var textUploadBuffer = MemoryUtil.memAllocFloat(8 * 256)
    private val textLayout = TextLayout()
    private val textBatch = TextVertexBatch()
    private var closed = false

    init {
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 0L)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(1, 4, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 2L * Float.SIZE_BYTES)
        glEnableVertexAttribArray(1)
        glBindVertexArray(textVao)
        glBindBuffer(GL_ARRAY_BUFFER, textVbo)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 8 * Float.SIZE_BYTES, 0L)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 8 * Float.SIZE_BYTES, 2L * Float.SIZE_BYTES)
        glEnableVertexAttribArray(1)
        glVertexAttribPointer(2, 4, GL_FLOAT, false, 8 * Float.SIZE_BYTES, 4L * Float.SIZE_BYTES)
        glEnableVertexAttribArray(2)
        glBindVertexArray(0)

        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, texture)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(
            GL_TEXTURE_2D,
            0,
            GL_R8,
            font.width,
            font.height,
            0,
            GL_RED,
            GL_UNSIGNED_BYTE,
            font.pixels,
        )
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glBindTexture(GL_TEXTURE_2D, 0)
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
        model.destructions.forEach { destruction ->
            project(destruction.position, camera, target, width, height)?.let { screen ->
                screenCircle(
                    batch,
                    screen.x,
                    screen.y,
                    25f + destruction.progress * 65f,
                    CombatPresentationColor.SELECTED.rgba.copy(alpha = 1f - destruction.progress),
                )
            }
        }
        model.autopilot?.let { route ->
            val from = project(route.from, camera, target, width, height)
            val destination = project(route.target, camera, target, width, height)
            if (from != null && destination != null) {
                line(batch, from.x, from.y, destination.x, destination.y, 2f, AUTOPILOT_ROUTE_COLOR)
            }
            if (destination != null) drawAutopilotMarker(batch, destination)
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

        glDisable(GL_DEPTH_TEST)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        if (batch.size > 0) {
            glUseProgram(program)
            glUniform2f(viewportLocation, width.toFloat(), height.toFloat())
            glBindVertexArray(vao)
            glBindBuffer(GL_ARRAY_BUFFER, vbo)
            if (uploadBuffer.capacity() < batch.size) {
                MemoryUtil.memFree(uploadBuffer)
                uploadBuffer = MemoryUtil.memAllocFloat(batch.size)
            }
            val vertices = uploadBuffer.clear().put(batch.values, 0, batch.size).flip()
            glBufferData(GL_ARRAY_BUFFER, vertices, GL_DYNAMIC_DRAW)
            glDrawArrays(GL_TRIANGLES, 0, batch.size / 6)
        }
        drawHud(model.hud, width, height)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glBindTexture(GL_TEXTURE_2D, 0)
        glBindVertexArray(0)
        glDisable(GL_BLEND)
        glEnable(GL_DEPTH_TEST)
        glUseProgram(0)
    }

    override fun close() {
        if (closed) return
        closed = true
        MemoryUtil.memFree(uploadBuffer)
        MemoryUtil.memFree(textUploadBuffer)
        font.close()
        glDeleteTextures(texture)
        glDeleteBuffers(vbo)
        glDeleteBuffers(textVbo)
        glDeleteVertexArrays(vao)
        glDeleteVertexArrays(textVao)
        glDeleteProgram(program)
        glDeleteProgram(textProgram)
    }

    private fun drawHud(model: CombatHudPresentation, width: Int, height: Int) {
        model.player?.let { drawHudText("КОРПУС  ${it.text}", 16f, 16f, 18f, width, height) }
        model.target?.let {
            drawHudText("ЦЕЛЬ  ${it.text}", width - 260f, 16f, 18f, width, height)
        }
        model.turnText?.let { drawHudText(it, width / 2f - 48f, 16f, 18f, width, height) }
        model.phaseText?.let { drawHudText(it, width / 2f - 90f, 40f, 15f, width, height) }
        model.remainingTicks?.let { drawHudText("ТИКИ  $it", width / 2f - 42f, 62f, 14f, width, height) }
        model.autopilotText?.let { drawHudText(it, 16f, 42f, 15f, width, height) }
        drawHudText(model.controlsText, 16f, height - 28f, 14f, width, height)
    }

    private fun drawHudText(text: String, x: Float, y: Float, size: Float, width: Int, height: Int) {
        val laidOut = textLayout.layout(text, Float.MAX_VALUE, font, size)
        textBatch.clear()
        laidOut.glyphs.forEach { positioned ->
            val glyph = positioned.glyph
            if (!glyph.hasBitmap) return@forEach
            val left = x + positioned.x + glyph.xOffset
            val top = y + positioned.y + glyph.yOffset
            textVertex(left, top, glyph.u0, glyph.v0, HUD_COLOR)
            textVertex(left + glyph.width, top, glyph.u1, glyph.v0, HUD_COLOR)
            textVertex(left + glyph.width, top + glyph.height, glyph.u1, glyph.v1, HUD_COLOR)
            textVertex(left, top, glyph.u0, glyph.v0, HUD_COLOR)
            textVertex(left + glyph.width, top + glyph.height, glyph.u1, glyph.v1, HUD_COLOR)
            textVertex(left, top + glyph.height, glyph.u0, glyph.v1, HUD_COLOR)
        }
        flushText(width, height)
    }

    private fun flushText(width: Int, height: Int) {
        if (textBatch.size == 0) return
        glUseProgram(textProgram)
        glUniform2f(textViewportLocation, width.toFloat(), height.toFloat())
        glUniform2f(textContentScaleLocation, 1f, 1f)
        glUniform1i(atlasLocation, 0)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, texture)
        glBindVertexArray(textVao)
        glBindBuffer(GL_ARRAY_BUFFER, textVbo)
        if (textUploadBuffer.capacity() < textBatch.size) {
            MemoryUtil.memFree(textUploadBuffer)
            textUploadBuffer = MemoryUtil.memAllocFloat(textBatch.size)
        }
        val vertices = textUploadBuffer.clear().put(textBatch.values, 0, textBatch.size).flip()
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_DYNAMIC_DRAW)
        glDrawArrays(GL_TRIANGLES, 0, textBatch.size / 8)
    }

    private fun textVertex(x: Float, y: Float, u: Float, v: Float, color: CombatRgba) {
        textBatch.vertex(x, y, u, v, color)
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
    }

    private fun drawAutopilotMarker(batch: VertexBatch, screen: Vector2f) {
        screenCircle(batch, screen.x, screen.y, 18f, AUTOPILOT_COLOR)
        line(batch, screen.x, screen.y - 30f, screen.x, screen.y + 22f, 2f, AUTOPILOT_COLOR)
        line(batch, screen.x, screen.y - 30f, screen.x + 18f, screen.y - 23f, 2f, AUTOPILOT_COLOR)
        line(batch, screen.x + 18f, screen.y - 23f, screen.x, screen.y - 16f, 2f, AUTOPILOT_COLOR)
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

    private class TextVertexBatch {
        var values = FloatArray(8 * 256)
            private set
        var size = 0
            private set

        fun clear() {
            size = 0
        }

        fun vertex(x: Float, y: Float, u: Float, v: Float, color: CombatRgba) {
            ensureCapacity(size + 8)
            values[size++] = x
            values[size++] = y
            values[size++] = u
            values[size++] = v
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
        val AUTOPILOT_COLOR = CombatRgba(0.15f, 0.85f, 1f, 1f)
        val AUTOPILOT_ROUTE_COLOR = AUTOPILOT_COLOR.copy(alpha = 0.65f)
        val HUD_COLOR = CombatRgba(0.9f, 0.95f, 1f, 1f)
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

        fun createProgram(
            vertexPath: String = "render/overlay.vert",
            fragmentPath: String = "render/overlay.frag",
        ): Int {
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
