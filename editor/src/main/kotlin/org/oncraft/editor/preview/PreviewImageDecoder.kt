package org.oncraft.editor.preview

import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import org.oncraft.core.errors.Result

/** Decodes the PNG written by the preview process into a Compose [PreviewImage]. */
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
}
