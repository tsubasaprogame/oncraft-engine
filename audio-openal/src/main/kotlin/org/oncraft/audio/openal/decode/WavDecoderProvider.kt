package org.oncraft.audio.openal.decode

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.PcmDecoder

/** Permissive built-in WAV provider (RFC 2361 PCM, no external codec). */
class WavDecoderProvider : AudioDecoderProvider {
    override val id: String = "openal-wav"
    override val extensions: Set<String> = setOf("wav")
    override val mimeTypes: Set<String> = setOf("audio/wav", "audio/x-wav", "audio/wave")

    override fun decode(file: File): PcmDecoder = WavDecoder(file)
}
