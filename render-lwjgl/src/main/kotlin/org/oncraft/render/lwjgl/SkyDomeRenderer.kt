package org.oncraft.render.lwjgl

import org.joml.Matrix4f
import org.lwjgl.opengl.GL33C.*
import org.lwjgl.stb.STBImage.*
import org.lwjgl.system.MemoryUtil
import java.io.Closeable
import java.nio.ByteBuffer

/** Equirectangular background at optical infinity: camera translation is discarded. */
class SkyDomeRenderer private constructor(
    background: DecodedImage?,
    nebula0: DecodedImage?,
    nebula1: DecodedImage?,
) : Closeable {
    internal var vao = 0; private set
    internal var texture = 0; private set
    internal var nebulaTexture0 = 0; private set
    internal var nebulaTexture1 = 0; private set
    internal var program = 0; private set
    private var closed = false
    private var inverseLocation = -1
    private var brightnessLocation = -1
    private var saturationLocation = -1
    private var timeLocation = -1
    private val rotationView = Matrix4f()
    private val inverse = Matrix4f()
    private val matrix = MemoryUtil.memAllocFloat(16)

    init {
        val previousProgram = glGetInteger(GL_CURRENT_PROGRAM)
        try {
            if (background != null) texture = uploadTexture(background, repeatS = true)
            if (nebula0 != null) nebulaTexture0 = uploadTexture(nebula0, repeatS = false)
            if (nebula1 != null) nebulaTexture1 = uploadTexture(nebula1, repeatS = false)
            program = createProgram()
            inverseLocation = uniform("uInverseViewProjection")
            brightnessLocation = uniform("uBrightness")
            saturationLocation = uniform("uSaturation")
            timeLocation = uniform("uTimeSeconds")
            glUseProgram(program)
            glUniform1i(uniform("uTexture"), 0)
            glUniform1i(uniform("uNebula0"), 1)
            glUniform1i(uniform("uNebula1"), 2)
            glUniform2f(
                uniform("uNebulaEnabled"),
                if (nebulaTexture0 == 0) 0f else 1f,
                if (nebulaTexture1 == 0) 0f else 1f,
            )
            glUseProgram(previousProgram)
            vao = glGenVertexArrays()
        } catch (failure: Throwable) { close(); throw failure }
    }

    fun draw(view: Matrix4f, projection: Matrix4f, options: SkyOptions, tick: Long = 0L) {
        if (closed || texture == 0 || !options.skyEnabled) return
        val previousProgram = glGetInteger(GL_CURRENT_PROGRAM)
        rotationView.set(view).setTranslation(0f, 0f, 0f)
        inverse.set(projection).mul(rotationView).invert()
        glUseProgram(program); matrix.clear()
        glUniformMatrix4fv(inverseLocation, false, inverse.get(matrix))
        glUniform1f(brightnessLocation, options.brightness)
        glUniform1f(saturationLocation, options.saturation)
        glUniform1f(timeLocation, tick / 30f)
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, texture)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, nebulaTexture0)
        glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, nebulaTexture1)
        glDisable(GL_DEPTH_TEST); glDepthMask(false)
        glBindVertexArray(vao); glDrawArrays(GL_TRIANGLES, 0, 3); glBindVertexArray(0)
        glDepthMask(true); glEnable(GL_DEPTH_TEST)
        glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, 0)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, 0)
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, 0)
        glUseProgram(previousProgram)
    }

    override fun close() {
        if (closed) return
        closed = true
        if (vao != 0) glDeleteVertexArrays(vao)
        if (texture != 0) glDeleteTextures(texture)
        if (nebulaTexture0 != 0) glDeleteTextures(nebulaTexture0)
        if (nebulaTexture1 != 0) glDeleteTextures(nebulaTexture1)
        if (program != 0) glDeleteProgram(program)
        vao = 0; texture = 0; nebulaTexture0 = 0; nebulaTexture1 = 0; program = 0
        MemoryUtil.memFree(matrix)
    }

    private fun uniform(name: String): Int = glGetUniformLocation(program, name).also {
        check(it >= 0) { "Missing sky shader uniform: $name" }
    }

    private fun createProgram(): Int {
        val vertex = compile(GL_VERTEX_SHADER, "/render/sky.vert")
        val fragment = try { compile(GL_FRAGMENT_SHADER, "/render/sky.frag") }
        catch (failure: Throwable) { glDeleteShader(vertex); throw failure }
        val linked = glCreateProgram()
        try {
            glAttachShader(linked, vertex); glAttachShader(linked, fragment); glLinkProgram(linked)
            check(glGetProgrami(linked, GL_LINK_STATUS) != GL_FALSE) { glGetProgramInfoLog(linked) }
            return linked
        } catch (failure: Throwable) { glDeleteProgram(linked); throw failure }
        finally { glDeleteShader(vertex); glDeleteShader(fragment) }
    }

    private fun compile(type: Int, path: String): Int {
        val source = requireNotNull(javaClass.getResource(path)) { "Missing shader $path" }.readText()
        val shader = glCreateShader(type)
        glShaderSource(shader, source); glCompileShader(shader)
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
            val log = glGetShaderInfoLog(shader); glDeleteShader(shader); error("$path: $log")
        }
        return shader
    }

    private data class DecodedImage(val pixels: ByteBuffer, val width: Int, val height: Int)

    companion object {
        fun fromResources(): SkyDomeRenderer {
            val background = decode("/render/space-panorama.png")
            val nebula0 = decode("/render/nebula-cyan.png")
            val nebula1 = decode("/render/nebula-violet.png")
            return try { SkyDomeRenderer(background, nebula0, nebula1) }
            finally { listOf(background, nebula0, nebula1).forEach { it?.let { image -> stbi_image_free(image.pixels) } } }
        }

        internal fun forTesting(
            pixels: ByteBuffer?,
            nebula0: ByteBuffer? = null,
            nebula1: ByteBuffer? = null,
        ) = SkyDomeRenderer(testImage(pixels), testImage(nebula0), testImage(nebula1))

        private fun testImage(pixels: ByteBuffer?) = pixels?.let { DecodedImage(it, 2, 2) }

        private fun decode(path: String): DecodedImage? {
            val bytes = SkyDomeRenderer::class.java.getResourceAsStream(path)?.use { it.readBytes() }
            if (bytes == null) {
                System.err.println("Sky texture is unavailable: $path")
                return null
            }
            val input = MemoryUtil.memAlloc(bytes.size); input.put(bytes).flip()
            val width = MemoryUtil.memAllocInt(1); val height = MemoryUtil.memAllocInt(1); val channels = MemoryUtil.memAllocInt(1)
            val decoded = try {
                val pixels = stbi_load_from_memory(input, width, height, channels, 4)
                if (pixels == null) null else DecodedImage(pixels, width.get(0), height.get(0))
            } finally {
                MemoryUtil.memFree(input); MemoryUtil.memFree(width); MemoryUtil.memFree(height); MemoryUtil.memFree(channels)
            }
            if (decoded == null) System.err.println("Sky texture is unreadable: $path: ${stbi_failure_reason()}")
            return decoded
        }

        private fun uploadTexture(image: DecodedImage, repeatS: Boolean): Int {
            val id = glGenTextures(); glBindTexture(GL_TEXTURE_2D, id)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, image.width, image.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, image.pixels)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, if (repeatS) GL_REPEAT else GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glGenerateMipmap(GL_TEXTURE_2D); glBindTexture(GL_TEXTURE_2D, 0)
            return id
        }
    }
}
