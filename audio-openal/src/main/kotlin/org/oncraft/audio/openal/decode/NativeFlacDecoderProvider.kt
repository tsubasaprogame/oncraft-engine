package org.oncraft.audio.openal.decode

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.UnsupportedAudioCodecException

/**
 * Permissive FLAC provider backed by the bundled claxon JNI library
 * (Apache-2.0). The provider is filtered out when the native library is
 * unavailable.
 */
class NativeFlacDecoderProvider internal constructor(
    private val availability: () -> Boolean,
) : AudioDecoderProvider {
    constructor() : this(NativeAudioCodecs::isAvailable)

    override val id: String = "native-claxon"
    override val extensions: Set<String> = setOf("flac")
    override val mimeTypes: Set<String> = setOf("audio/flac", "audio/x-flac")
    override val priority: Int = NATIVE_PRIORITY
    override val isAvailable: Boolean get() = availability()

    override fun decode(file: File): PcmDecoder {
        if (!isAvailable) throw UnsupportedAudioCodecException("flac")
        return NativePcmDecoder(file, NativeCodec.FLAC)
    }

    private companion object {
        const val NATIVE_PRIORITY = 100
    }
}
