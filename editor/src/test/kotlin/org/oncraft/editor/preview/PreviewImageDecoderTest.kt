package org.oncraft.editor.preview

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
}
