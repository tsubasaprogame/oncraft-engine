package org.oncraft.audio.openal.decode

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.AudioDecoderRegistry
import org.oncraft.audio.pcm.PcmDecoder

/**
 * Resolves an audio file to a [PcmDecoder] through the decoder provider SPI.
 *
 * Providers are discovered with [java.util.ServiceLoader]. WAV/OGG and the
 * permissive native MP3/FLAC providers ship in this module; the optional,
 * non-default `:audio-codecs-lgpl` module can add JLayer/jFLAC fallbacks. When
 * no provider claims an extension the factory throws
 * `UnsupportedAudioCodecException`, an ordinary `IOException` that the OpenAL
 * backend logs and skips.
 */
object DecoderFactory {
    private val registry: AudioDecoderRegistry by lazy {
        AudioDecoderRegistry(AudioDecoderRegistry.discover())
    }

    fun open(file: File): PcmDecoder = registry.open(file)

    /** Codecs available in this runtime, for diagnostics and tests. */
    fun availableExtensions(): Set<String> = registry.availableExtensions

    /** Registered provider descriptors, for diagnostics and tests. */
    fun providers(): List<AudioDecoderProvider> = registry.providers
}
