package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.lwjgl.opengl.GL33C
import java.io.Closeable
import java.nio.ByteBuffer

class CubeWeatherField(private val size: Int = 256) : Closeable {
    private val targets = IntArray(3) { createTarget() }
    private val framebuffer = GL33C.glGenFramebuffers()
    private val program = GlShaderProgram("render/fullscreen.vert", "render/cloud-weather.frag")
    private val keys = WeatherKeyframes()
    private val seedOffset = seedOffset(17)
    private var initialized = false
    private var closed = false

    val blend: Float get() = keys.blend

    internal fun update(time: Float, blitter: CloudBlitter) {
        CloudGlState().use {
            GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, framebuffer)
            GL33C.glViewport(0, 0, size, size)
            GL33C.glDisable(GL33C.GL_DEPTH_TEST)
            GL33C.glDisable(GL33C.GL_BLEND)
            GL33C.glDisable(GL33C.GL_CULL_FACE)
            program.use()
            GL33C.glUniform1f(program.uniform("uFaceSize"), size.toFloat())
            GL33C.glUniform1f(program.uniform("uCloudScale"), 3.2f)
            GL33C.glUniform3f(program.uniform("uSeedOffset"), seedOffset.x, seedOffset.y, seedOffset.z)
            if (!initialized) {
                keys.reset(time)
                for (face in 0 until 6) bakeFace(0, time, face, blitter)
                initialized = true
            }
            keys.nextFace(time)?.let { face -> bakeFace(keys.bakeIndex, keys.bakeTime, face, blitter) }
        }
        keys.advance(time)
    }

    fun bind(currentUnit: Int, nextUnit: Int) {
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0 + currentUnit)
        GL33C.glBindTexture(GL33C.GL_TEXTURE_CUBE_MAP, targets[keys.currentIndex])
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0 + nextUnit)
        GL33C.glBindTexture(GL33C.GL_TEXTURE_CUBE_MAP, targets[keys.nextIndex])
    }

    override fun close() {
        if (closed) return
        closed = true
        targets.forEach(GL33C::glDeleteTextures)
        GL33C.glDeleteFramebuffers(framebuffer)
        program.close()
    }

    private fun bakeFace(target: Int, time: Float, face: Int, blitter: CloudBlitter) {
        GL33C.glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0,
            GL33C.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, targets[target], 0)
        check(GL33C.glCheckFramebufferStatus(GL33C.GL_FRAMEBUFFER) == GL33C.GL_FRAMEBUFFER_COMPLETE) {
            "Incomplete cloud weather framebuffer"
        }
        GL33C.glUniform1f(program.uniform("uWeatherTime"), time)
        GL33C.glUniform1f(program.uniform("uFace"), face.toFloat())
        blitter.draw()
    }

    private fun createTarget(): Int {
        val texture = GL33C.glGenTextures()
        GL33C.glBindTexture(GL33C.GL_TEXTURE_CUBE_MAP, texture)
        for (face in 0 until 6) {
            GL33C.glTexImage2D(GL33C.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0, GL33C.GL_RG8,
                size, size, 0, GL33C.GL_RG, GL33C.GL_UNSIGNED_BYTE, null as ByteBuffer?)
        }
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_CUBE_MAP, GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_LINEAR)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_CUBE_MAP, GL33C.GL_TEXTURE_MAG_FILTER, GL33C.GL_LINEAR)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_CUBE_MAP, GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_CLAMP_TO_EDGE)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_CUBE_MAP, GL33C.GL_TEXTURE_WRAP_T, GL33C.GL_CLAMP_TO_EDGE)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_CUBE_MAP, GL33C.GL_TEXTURE_WRAP_R, GL33C.GL_CLAMP_TO_EDGE)
        return texture
    }

    private fun seedOffset(seed: Int): Vector3f {
        var state = seed.toLong() and 0xffffffffL
        if (state == 0L) state = 1
        fun next(): Float {
            state = (state + 0x6D2B79F5L) and 0xffffffffL
            var t = state
            t = ((t xor (t ushr 15)) * (t or 1)) and 0xffffffffL
            t = (t xor ((t + (((t xor (t ushr 7)) * (t or 61)) and 0xffffffffL)) and 0xffffffffL)) and 0xffffffffL
            return ((t xor (t ushr 14)) and 0xffffffffL).toFloat() / 4294967296f
        }
        return Vector3f(next() * 100f - 50f, next() * 100f - 50f, next() * 100f - 50f)
    }
}
