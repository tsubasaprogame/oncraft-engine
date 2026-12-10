package org.oncraft.audio.pcm

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AudioDecoderRegistryTest {
    private val fakeDecoder = FakeDecoder()

    @Test
    fun `resolves providers by normalized extension`() {
        val provider = FakeProvider("fake", setOf("WAV", ".ogg"), fakeDecoder)
        val registry = AudioDecoderRegistry(listOf(provider))

        assertEquals(setOf("wav", "ogg"), registry.availableExtensions)
        assertSame(provider, registry.providerFor("wav"))
        assertSame(provider, registry.providerFor(".OGG"))
        assertTrue(registry.supports(File("sound.WAV")))
        assertSame(fakeDecoder, registry.open(File("sound.wav")))
    }

    @Test
    fun `unknown codec reports available extensions and optional module`() {
        val registry = AudioDecoderRegistry(
            listOf(FakeProvider("fake", setOf("wav"), fakeDecoder)),
        )

        val error = assertFailsWith<UnsupportedAudioCodecException> {
            registry.open(File("music.mp3"))
        }

        assertEquals("mp3", error.extension)
        assertEquals(setOf("wav"), error.availableExtensions)
        assertTrue(error.message!!.contains("mp3"))
        assertTrue(error.message!!.contains("audio-codecs-lgpl"))
    }

    @Test
    fun `unknown extension is an IOException not a crash`() {
        val registry = AudioDecoderRegistry(emptyList())

        val error = assertFailsWith<java.io.IOException> { registry.open(File("thing.xyz")) }
        assertTrue(error is UnsupportedAudioCodecException)
        assertEquals(emptySet(), error.availableExtensions)
    }

    @Test
    fun `duplicate extensions keep the first provider`() {
        val first = FakeProvider("first", setOf("mp3"), fakeDecoder)
        val second = FakeProvider("second", setOf("mp3"), fakeDecoder)
        val registry = AudioDecoderRegistry(listOf(first, second))

        assertSame(first, registry.providerFor("mp3"))
        assertEquals(listOf("first"), registry.providers.map { it.id })
    }

    @Test
    fun `higher priority provider replaces an earlier duplicate`() {
        val optional = FakeProvider("optional", setOf("mp3"), fakeDecoder, priority = 0)
        val native = FakeProvider("native", setOf("mp3"), fakeDecoder, priority = 100)
        val registry = AudioDecoderRegistry(listOf(optional, native))

        assertSame(native, registry.providerFor("mp3"))
        assertEquals(listOf("native"), registry.providers.map { it.id })
    }

    @Test
    fun `unavailable providers are skipped`() {
        val unavailable = FakeProvider("unavailable", setOf("mp3"), fakeDecoder, isAvailable = false)
        val registry = AudioDecoderRegistry(listOf(unavailable))

        assertEquals(emptySet(), registry.availableExtensions)
        assertTrue(registry.providerFor("mp3") == null)
    }

    @Test
    fun `providers without usable extensions are ignored`() {
        val registry = AudioDecoderRegistry(
            listOf(FakeProvider("empty", emptySet(), fakeDecoder), FakeProvider("dots", setOf(".", " "), fakeDecoder)),
        )

        assertEquals(emptySet(), registry.availableExtensions)
        assertEquals(emptyList(), registry.providers)
    }

    @Test
    fun `service loader discovers providers from the test classpath`() {
        val discovered = AudioDecoderRegistry.discover()

        assertTrue(discovered.any { it.id == "engine-test-fake" }, "ServiceLoader must see the fake provider")
        AudioDecoderRegistry(discovered).open(File("sample.fake")).use { decoder ->
            assertEquals(PcmFormat(8000, 1), decoder.format)
            assertEquals(null, decoder.read(2))
        }
    }

    private class FakeProvider(
        override val id: String,
        override val extensions: Set<String>,
        private val decoder: PcmDecoder,
        override val priority: Int = 0,
        override val isAvailable: Boolean = true,
    ) : AudioDecoderProvider {
        override val mimeTypes: Set<String> = emptySet()
        override fun decode(file: File): PcmDecoder = decoder
    }

    private class FakeDecoder(override val format: PcmFormat = PcmFormat(8000, 1)) : PcmDecoder {
        override fun read(maxBytes: Int): ByteArray? = null
        override fun close() = Unit
    }
}
