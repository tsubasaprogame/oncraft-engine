package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL33C
import org.lwjgl.stb.STBImage
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.io.Closeable

class StbTexture private constructor(private val id: Int) : Closeable {
    private var closed = false

    fun bind(unit: Int) {
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0 + unit)
        GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, id)
    }

    override fun close() {
        if (closed) return
        closed = true
        GL33C.glDeleteTextures(id)
    }

    companion object {
        fun fromResource(path: String): StbTexture {
            val bytes = requireNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(path)) {
                "Missing texture: $path"
            }.use { it.readBytes() }
            val encoded = MemoryUtil.memAlloc(bytes.size).put(bytes).flip()
            val dimensions = IntArray(2)
            val decoded = try {
                MemoryStack.stackPush().use { stack ->
                    val width = stack.mallocInt(1)
                    val height = stack.mallocInt(1)
                    val channels = stack.mallocInt(1)
                    STBImage.stbi_set_flip_vertically_on_load(true)
                    val pixels = STBImage.stbi_load_from_memory(encoded, width, height, channels, STBImage.STBI_rgb_alpha)
                        ?: error("Unable to decode texture $path: ${STBImage.stbi_failure_reason()}")
                    dimensions[0] = width[0]
                    dimensions[1] = height[0]
                    pixels
                }
            } finally {
                MemoryUtil.memFree(encoded)
            }
            val texture = GL33C.glGenTextures()
            try {
                GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, texture)
                GL33C.glPixelStorei(GL33C.GL_UNPACK_ALIGNMENT, 1)
                GL33C.glTexImage2D(GL33C.GL_TEXTURE_2D, 0, GL33C.GL_RGBA8, dimensions[0], dimensions[1],
                    0, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, decoded)
                GL33C.glGenerateMipmap(GL33C.GL_TEXTURE_2D)
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_LINEAR_MIPMAP_LINEAR)
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_MAG_FILTER, GL33C.GL_LINEAR)
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_REPEAT)
                GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_WRAP_T, GL33C.GL_REPEAT)
            } finally {
                STBImage.stbi_image_free(decoded)
            }
            return StbTexture(texture)
        }
    }
}
