package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL33C
import org.lwjgl.system.MemoryStack
import java.io.Closeable
import java.nio.ByteBuffer

internal class CloudBlitter : Closeable {
    private val vao = GL33C.glGenVertexArrays()
    private val vbo = GL33C.glGenBuffers()
    private var closed = false

    init {
        val vertices = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, 1f)
        GL33C.glBindVertexArray(vao)
        MemoryStack.stackPush().use { stack ->
            GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, vbo)
            GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, stack.mallocFloat(vertices.size).put(vertices).flip(), GL33C.GL_STATIC_DRAW)
        }
        GL33C.glVertexAttribPointer(0, 2, GL33C.GL_FLOAT, false, 8, 0)
        GL33C.glEnableVertexAttribArray(0)
        GL33C.glBindVertexArray(0)
    }

    fun draw() {
        GL33C.glBindVertexArray(vao)
        GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 6)
    }

    override fun close() {
        if (closed) return
        closed = true
        GL33C.glDeleteBuffers(vbo)
        GL33C.glDeleteVertexArrays(vao)
    }
}

internal class CloudGlState : Closeable {
    private val framebuffer = GL33C.glGetInteger(GL33C.GL_FRAMEBUFFER_BINDING)
    private val program = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM)
    private val vao = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING)
    private val viewport = IntArray(4).also { GL33C.glGetIntegerv(GL33C.GL_VIEWPORT, it) }
    private val clear = FloatArray(4).also { GL33C.glGetFloatv(GL33C.GL_COLOR_CLEAR_VALUE, it) }
    private val depth = GL33C.glIsEnabled(GL33C.GL_DEPTH_TEST)
    private val blend = GL33C.glIsEnabled(GL33C.GL_BLEND)
    private val cull = GL33C.glIsEnabled(GL33C.GL_CULL_FACE)

    override fun close() {
        GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, framebuffer)
        GL33C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        GL33C.glUseProgram(program)
        GL33C.glBindVertexArray(vao)
        GL33C.glClearColor(clear[0], clear[1], clear[2], clear[3])
        restore(GL33C.GL_DEPTH_TEST, depth)
        restore(GL33C.GL_BLEND, blend)
        restore(GL33C.GL_CULL_FACE, cull)
        GL33C.glDepthMask(true)
    }

    private fun restore(capability: Int, enabled: Boolean) {
        if (enabled) GL33C.glEnable(capability) else GL33C.glDisable(capability)
    }
}

class CloudNoiseVolumes : Closeable {
    val noise: Int
    val erosion: Int
    internal val blitter = CloudBlitter()
    private val program = GlShaderProgram("render/fullscreen.vert", "render/cloud-noise.frag")
    private val framebuffer = GL33C.glGenFramebuffers()
    private var closed = false

    init {
        noise = createVolume(GL33C.GL_RG8, GL33C.GL_RG)
        erosion = createVolume(GL33C.GL_R8, GL33C.GL_RED)
        try {
            bake()
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun bind(unitNoise: Int, unitErosion: Int) {
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0 + unitNoise)
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, noise)
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0 + unitErosion)
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, erosion)
    }

    override fun close() {
        if (closed) return
        closed = true
        GL33C.glDeleteTextures(noise)
        GL33C.glDeleteTextures(erosion)
        GL33C.glDeleteFramebuffers(framebuffer)
        program.close()
        blitter.close()
    }

    private fun createVolume(internalFormat: Int, format: Int): Int {
        val texture = GL33C.glGenTextures()
        GL33C.glBindTexture(GL33C.GL_TEXTURE_3D, texture)
        GL33C.glTexImage3D(GL33C.GL_TEXTURE_3D, 0, internalFormat, SIZE, SIZE, SIZE, 0,
            format, GL33C.GL_UNSIGNED_BYTE, null as ByteBuffer?)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_LINEAR)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_MAG_FILTER, GL33C.GL_LINEAR)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_REPEAT)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_WRAP_T, GL33C.GL_REPEAT)
        GL33C.glTexParameteri(GL33C.GL_TEXTURE_3D, GL33C.GL_TEXTURE_WRAP_R, GL33C.GL_REPEAT)
        return texture
    }

    private fun bake() {
        CloudGlState().use {
            GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, framebuffer)
            GL33C.glViewport(0, 0, SIZE, SIZE)
            GL33C.glDisable(GL33C.GL_DEPTH_TEST)
            GL33C.glDisable(GL33C.GL_BLEND)
            GL33C.glDisable(GL33C.GL_CULL_FACE)
            program.use()
            GL33C.glUniform1f(program.uniform("uSize"), SIZE.toFloat())
            for (texture in listOf(noise, erosion)) {
                for (layer in 0 until SIZE) {
                    GL33C.glFramebufferTextureLayer(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0, texture, 0, layer)
                    check(GL33C.glCheckFramebufferStatus(GL33C.GL_FRAMEBUFFER) == GL33C.GL_FRAMEBUFFER_COMPLETE) {
                        "Incomplete cloud noise framebuffer"
                    }
                    GL33C.glUniform1f(program.uniform("uLayer"), layer.toFloat())
                    blitter.draw()
                }
            }
        }
    }

    companion object {
        const val SIZE = 64
    }
}
