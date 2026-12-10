package org.oncraft.audio.openal.decode

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.PcmDecoder

/** Permissive built-in OGG Vorbis provider backed by LWJGL stb_vorbis. */
class OggDecoderProvider : AudioDecoderProvider {
    override val id: String = "openal-ogg"
    override val extensions: Set<String> = setOf("ogg")
    override val mimeTypes: Set<String> = setOf("audio/ogg", "audio/vorbis", "application/ogg")

    override fun decode(file: File): PcmDecoder = OggDecoder(file)
}
