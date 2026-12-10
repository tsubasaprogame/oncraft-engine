package org.oncraft.audio.codecs.lgpl

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.oncraft.audio.openal.decode.DecoderFactory
import org.oncraft.audio.pcm.PcmDecoder

class LgplCodecTest {
    @Test
    fun `mp3 decodes in bounded chunks`() =
        assertDecodes(Mp3Decoder(projectFile("content/assets/audio/ui/Bubble_Paff.mp3")))

    @Test
    fun `flac decodes in bounded chunks`() =
        assertDecodes(FlacDecoder(resourceFile("sample.flac")))

    @Test
    fun `providers register mime types and extensions`() {
        val mp3 = Mp3DecoderProvider()
        val flac = FlacDecoderProvider()

        assertEquals("jlayer-mp3", mp3.id)
        assertEquals(setOf("mp3"), mp3.extensions)
        assertTrue("audio/mpeg" in mp3.mimeTypes)
        assertEquals("jflac-flac", flac.id)
        assertEquals(setOf("flac"), flac.extensions)
        assertTrue("audio/flac" in flac.mimeTypes)
    }

    @Test
    fun `service loader registers the LGPL providers and decodes through the factory`() {
        val discoveredIds = org.oncraft.audio.pcm.AudioDecoderRegistry.discover().map { it.id }
        assertTrue(
            discoveredIds.containsAll(setOf("jlayer-mp3", "jflac-flac")),
            "LGPL providers must be registered: $discoveredIds",
        )

        val extensions = DecoderFactory.availableExtensions()
        assertTrue(extensions.containsAll(setOf("wav", "ogg", "mp3", "flac")), "available: $extensions")

        // With the permissive native library present the native provider wins;
        // without it the LGPL provider is the fallback. Both must decode.
        assertDecodes(DecoderFactory.open(projectFile("content/assets/audio/ui/Bubble_Paff.mp3")))
        assertDecodes(DecoderFactory.open(resourceFile("sample.flac")))
    }

    private fun assertDecodes(decoder: PcmDecoder) {
        decoder.use {
            assertTrue(it.format.sampleRate > 0)
            assertTrue(it.format.channels in 1..2)
            assertEquals(16, it.format.bitsPerSample)
            val first = it.read(4096)
            assertNotNull(first)
            assertTrue(first.isNotEmpty())
            assertTrue(first.size <= 4096)
            assertEquals(0, first.size % 2)
            var chunks = 0
            while (true) {
                val chunk = it.read(4096) ?: break
                assertTrue(chunk.isNotEmpty())
                assertTrue(chunk.size <= 4096)
                assertEquals(0, chunk.size % 2)
                assertTrue(++chunks < 100_000, "Decoder did not reach EOF")
            }
            it.close()
        }
    }

    private fun resourceFile(name: String): File =
        File(javaClass.getResource("/audio/$name")!!.toURI())

    private fun projectFile(path: String): File {
        val direct = File(path)
        if (direct.exists()) return direct
        return File("..", path).canonicalFile.also { assertTrue(it.exists(), "Missing fixture: $path") }
    }
}
