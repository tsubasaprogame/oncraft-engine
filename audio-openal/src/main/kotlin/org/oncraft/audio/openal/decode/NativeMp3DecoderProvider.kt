package org.oncraft.audio.openal.decode

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.UnsupportedAudioCodecException

/**
 * Permissive MP3 provider backed by the bundled minimp3 JNI library (MIT).
 * The provider is filtered out when the native library is unavailable.
 */
class NativeMp3DecoderProvider internal constructor(
    private val availability: () -> Boolean,
) : AudioDecoderProvider {
    constructor() : this(NativeAudioCodecs::isAvailable)

    override val id: String = "native-minimp3"
    override val extensions: Set<String> = setOf("mp3")
    override val mimeTypes: Set<String> = setOf("audio/mpeg", "audio/mp3", "audio/x-mp3")
    override val priority: Int = NATIVE_PRIORITY
    override val isAvailable: Boolean get() = availability()

    override fun decode(file: File): PcmDecoder {
        if (!isAvailable) throw UnsupportedAudioCodecException("mp3")
        return NativePcmDecoder(file, NativeCodec.MP3)
    }

    private companion object {
        const val NATIVE_PRIORITY = 100
    }
}
