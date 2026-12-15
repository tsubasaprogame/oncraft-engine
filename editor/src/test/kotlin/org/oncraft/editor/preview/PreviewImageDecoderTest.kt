package org.oncraft.editor.preview

import androidx.compose.ui.graphics.asSkiaBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.core.errors.Result

class PreviewImageDecoderTest {

    @Test
    fun `decodes png bytes to an image bitmap with pixel dimensions`() {
        val result = PreviewImageDecoder.decode(previewPngBytes(width = 12, height = 7))

        assertTrue(result is Result.Success)
        assertEquals(12, result.value.width)
        assertEquals(7, result.value.height)
        assertEquals(12, result.value.bitmap.width)
        assertEquals(7, result.value.bitmap.height)
    }

    @Test
    fun `invalid bytes map to a decode failure`() {
        val result = PreviewImageDecoder.decode("not an image".toByteArray())

        assertTrue(result is Result.Failure)
        assertEquals(
            PreviewErrorKind.DECODE,
            (result.error as PreviewException).kind,
        )
    }

    @Test
    fun `empty bytes map to a decode failure`() {
        val result = PreviewImageDecoder.decode(ByteArray(0))

        assertTrue(result is Result.Failure)
        assertEquals(
            PreviewErrorKind.DECODE,
            (result.error as PreviewException).kind,
        )
    }

    @Test
    fun `decodes raw top-down rgba8 frames with pixel colors`() {
        // 2x2: red, green / blue, opaque white
        val rgba = byteArrayOf(
            255.toByte(), 0, 0, 255.toByte(),
            0, 255.toByte(), 0, 255.toByte(),
            0, 0, 255.toByte(), 255.toByte(),
            255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(),
        )

        val result = PreviewImageDecoder.decodeRgba(2, 2, rgba)

        assertTrue(result is Result.Success)
        assertEquals(2, result.value.width)
        assertEquals(2, result.value.height)
        assertEquals(2, result.value.bitmap.width)
        assertEquals(2, result.value.bitmap.height)
        val skia = result.value.bitmap.asSkiaBitmap()
        assertEquals(0xFFFF0000.toInt(), skia.getColor(0, 0))
        assertEquals(0xFF00FF00.toInt(), skia.getColor(1, 0))
        assertEquals(0xFF0000FF.toInt(), skia.getColor(0, 1))
        assertEquals(0xFFFFFFFF.toInt(), skia.getColor(1, 1))
    }

    @Test
    fun `raw decode rejects invalid dimensions and byte counts`() {
        val zeroWidth = PreviewImageDecoder.decodeRgba(0, 2, ByteArray(0))
        assertEquals(PreviewErrorKind.DECODE, ((zeroWidth as Result.Failure).error as PreviewException).kind)

        val short = PreviewImageDecoder.decodeRgba(2, 2, ByteArray(15))
        assertTrue(short is Result.Failure)
        assertEquals(PreviewErrorKind.DECODE, (short.error as PreviewException).kind)
        assertTrue(short.error.message.orEmpty().contains("expected 16"))

        val tooLarge = PreviewImageDecoder.decodeRgba(100_000, 100_000, ByteArray(0))
        assertTrue(tooLarge is Result.Failure)
        assertEquals(PreviewErrorKind.DECODE, (tooLarge.error as PreviewException).kind)
    }
}
