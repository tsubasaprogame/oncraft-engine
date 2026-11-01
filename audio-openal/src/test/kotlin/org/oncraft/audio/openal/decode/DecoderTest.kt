package org.oncraft.audio.openal.decode

import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class DecoderTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `wav decodes in bounded chunks`() = assertDecodes(DecoderFactory.open(projectFile("content/assets/audio/ui/click.wav")))

    @Test
    fun `mp3 decodes in bounded chunks`() = assertDecodes(DecoderFactory.open(projectFile("content/assets/audio/ui/Bubble_Paff.mp3")))

    @Test
    fun `ogg decodes in bounded chunks`() = assertDecodes(DecoderFactory.open(resourceFile("sample.ogg")))

    @Test
    fun `flac decodes in bounded chunks`() = assertDecodes(DecoderFactory.open(resourceFile("sample.flac")))

    @Test
    fun `wav mono 8 bit converts unsigned samples to pcm16`() {
        val file = tempDir.resolve("mono8.wav")
        writeWav(file, channels = 1, bits = 8, data = byteArrayOf(0, 127, 255.toByte()))

        WavDecoder(file).use { decoder ->
            assertEquals(PcmFormat(8000, 1), decoder.format)
            assertContentEquals(
                byteArrayOf(0, 128.toByte(), 0, 255.toByte(), 0, 127),
                decoder.read(16),
            )
            assertEquals(null, decoder.read(16))
            decoder.close()
        }
    }

    @Test
    fun `wav stereo 16 bit preserves little endian pcm`() {
        val file = tempDir.resolve("stereo16.wav")
        val pcm = byteArrayOf(1, 0, 255.toByte(), 255.toByte(), 2, 0, 254.toByte(), 255.toByte())
        writeWav(file, channels = 2, bits = 16, data = pcm)

        WavDecoder(file).use { decoder ->
            assertEquals(PcmFormat(8000, 2), decoder.format)
            assertContentEquals(pcm, decoder.read(16))
        }
    }

    @Test
    fun `wav 24 bit downshifts samples to pcm16`() {
        val file = tempDir.resolve("mono24.wav")
        writeWav(file, channels = 1, bits = 24, data = byteArrayOf(1, 2, 3, 4, 5, 6))

        WavDecoder(file).use { decoder ->
            assertEquals(PcmFormat(8000, 1), decoder.format)
            assertContentEquals(byteArrayOf(2, 3, 5, 6), decoder.read(16))
        }
    }

    @Test
    fun `wav rejects broken or unsupported data`() {
        val truncated = tempDir.resolve("truncated.wav").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val unsupported = tempDir.resolve("float.wav")
        writeWav(unsupported, channels = 1, bits = 16, data = byteArrayOf(0, 0), formatTag = 3)
        val odd = tempDir.resolve("odd.wav")
        writeWav(odd, channels = 1, bits = 16, data = byteArrayOf(0))

        assertFailsWith<IOException> { WavDecoder(truncated) }
        assertFailsWith<IOException> { WavDecoder(unsupported) }
        assertFailsWith<IOException> { WavDecoder(odd) }
    }

    @Test
    fun `generated spatial combat sounds are mono pcm wav`() {
        listOf("laser", "hit", "explosion", "module_break", "engine").forEach { name ->
            val file = projectFile("content/assets/audio/combat/$name.wav")
            WavDecoder(file).use { decoder ->
                assertEquals(1, decoder.format.channels, "$name must be mono")
                assertEquals(16, decoder.format.bitsPerSample, "$name must be PCM16")
            }
            assertDecodes(DecoderFactory.open(file))
        }

        listOf("laser_previous_old", "hit_old", "explosion_old").forEach { name ->
            assertTrue(projectFile("content/assets/audio/combat/$name.wav").exists())
        }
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

    private fun writeWav(
        file: File,
        channels: Int,
        bits: Int,
        data: ByteArray,
        formatTag: Int = 1,
    ) {
        val byteRate = 8000 * channels * bits / 8
        val blockAlign = channels * bits / 8
        file.outputStream().buffered().use { output ->
            output.write("RIFF".toByteArray())
            output.writeLe(36 + data.size)
            output.write("WAVEfmt ".toByteArray())
            output.writeLe(16)
            output.writeLe(formatTag, 2)
            output.writeLe(channels, 2)
            output.writeLe(8000)
            output.writeLe(byteRate)
            output.writeLe(blockAlign, 2)
            output.writeLe(bits, 2)
            output.write("data".toByteArray())
            output.writeLe(data.size)
            output.write(data)
        }
    }

    private fun java.io.OutputStream.writeLe(value: Int, bytes: Int = 4) {
        repeat(bytes) { index -> write((value ushr (index * 8)) and 0xff) }
    }
}
