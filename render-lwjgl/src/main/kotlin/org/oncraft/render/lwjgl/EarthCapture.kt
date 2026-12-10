package org.oncraft.render.lwjgl

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.lwjgl.opengl.GL33C
import org.lwjgl.system.MemoryUtil
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.ceil

object EarthCapture {
    fun shouldRecord(preview: Boolean, hasSnapshot: Boolean): Boolean = preview || hasSnapshot

    fun flipRgbaRows(source: ByteArray, width: Int, height: Int): ByteArray {
        require(width >= 0 && height >= 0 && source.size == width * height * 4) { "Invalid RGBA dimensions" }
        val stride = width * 4
        return ByteArray(source.size).also { target ->
            for (row in 0 until height) {
                System.arraycopy(source, row * stride, target, (height - row - 1) * stride, stride)
            }
        }
    }

    fun write(path: Path, width: Int, height: Int, frameTimesNanos: List<Long>, renderedFrames: Int) {
        require(width > 0 && height > 0) { "Cannot capture an empty framebuffer" }
        val buffer = MemoryUtil.memAlloc(width * height * 4)
        val pixels = try {
            GL33C.glPixelStorei(GL33C.GL_PACK_ALIGNMENT, 1)
            GL33C.glReadPixels(0, 0, width, height, GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, buffer)
            val bytes = ByteArray(buffer.capacity())
            buffer.get(bytes)
            flipRgbaRows(bytes, width, height)
        } finally {
            MemoryUtil.memFree(buffer)
        }
        val glError = GL33C.glGetError()
        val renderer = GL33C.glGetString(GL33C.GL_RENDERER) ?: "unknown"
        val vendor = GL33C.glGetString(GL33C.GL_VENDOR) ?: "unknown"
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        var offset = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = pixels[offset].toInt() and 0xff
                val g = pixels[offset + 1].toInt() and 0xff
                val b = pixels[offset + 2].toInt() and 0xff
                val a = pixels[offset + 3].toInt() and 0xff
                image.setRGB(x, y, (a shl 24) or (r shl 16) or (g shl 8) or b)
                offset += 4
            }
        }
        Files.createDirectories(path.toAbsolutePath().parent)
        ImageIO.write(image, "png", path.toFile())
        val reportPath = path.resolveSibling(path.fileName.toString().substringBeforeLast('.') + ".json")
        jacksonObjectMapper().writerWithDefaultPrettyPrinter().writeValue(
            reportPath.toFile(),
            report(width, height, frameTimesNanos, renderedFrames, renderer, vendor, glError),
        )
    }

    internal fun report(
        width: Int,
        height: Int,
        frameTimesNanos: List<Long>,
        renderedFrames: Int,
        renderer: String,
        vendor: String,
        glError: Int,
    ): LinkedHashMap<String, Any> {
        val total = frameTimesNanos.sum()
        val sorted = frameTimesNanos.sorted()
        val p95 = if (sorted.isEmpty()) 0L else sorted[ceil(sorted.size * 0.95).toInt() - 1]
        return linkedMapOf(
            "width" to width,
            "height" to height,
            "renderedFrames" to renderedFrames,
            "frames" to frameTimesNanos.size,
            "averageFps" to if (total > 0) frameTimesNanos.size * 1_000_000_000.0 / total else 0.0,
            "p95FrameMs" to p95 / 1_000_000.0,
            "gpuRenderer" to renderer,
            "gpuVendor" to vendor,
            "glError" to glError,
        )
    }
}
