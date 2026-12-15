package org.oncraft.editor.preview

import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.oncraft.core.errors.Result

/** Decodes preview PNGs and session v2 raw RGBA8 frames into Compose [PreviewImage]s. */
object PreviewImageDecoder {

    fun decode(pngBytes: ByteArray): Result<PreviewImage> {
        if (pngBytes.isEmpty()) {
            return Result.Failure(
                PreviewException(PreviewErrorKind.DECODE, "preview output is empty"),
            )
        }
        return try {
            val image = Image.makeFromEncoded(pngBytes)
            val bitmap = image.toComposeImageBitmap()
            Result.Success(PreviewImage(bitmap, image.width, image.height))
        } catch (error: Exception) {
            Result.Failure(
                PreviewException(
                    PreviewErrorKind.DECODE,
                    "preview PNG could not be decoded: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }
    }

    /**
     * Decode a raw top-down, tightly packed RGBA8 frame from session protocol
     * v2 (four bytes per pixel, row-major, no row padding) without a PNG
     * round-trip.
     */
    fun decodeRgba(width: Int, height: Int, rgba: ByteArray): Result<PreviewImage> {
        if (width <= 0 || height <= 0) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.DECODE,
                    "preview raw frame has invalid dimensions ${width}x$height",
                ),
            )
        }
        val expectedBytes = width.toLong() * height.toLong() * 4L
        if (expectedBytes > Int.MAX_VALUE) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.DECODE,
                    "preview raw frame ${width}x$height is too large to decode",
                ),
            )
        }
        if (rgba.size.toLong() != expectedBytes) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.DECODE,
                    "preview raw frame is ${rgba.size} bytes, expected $expectedBytes for ${width}x$height RGBA8",
                ),
            )
        }
        return try {
            val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
            val image = Image.makeRaster(info, rgba, width * 4)
            val bitmap = image.toComposeImageBitmap()
            Result.Success(PreviewImage(bitmap, width, height))
        } catch (error: Exception) {
            Result.Failure(
                PreviewException(
                    PreviewErrorKind.DECODE,
                    "preview raw RGBA frame could not be decoded: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }
    }
}
