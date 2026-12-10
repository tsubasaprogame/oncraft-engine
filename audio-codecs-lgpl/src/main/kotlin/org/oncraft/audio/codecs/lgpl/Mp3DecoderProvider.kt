package org.oncraft.audio.codecs.lgpl

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.PcmDecoder

/** Optional MP3 provider backed by JLayer (LGPL-2.1). Not in the default distribution. */
class Mp3DecoderProvider : AudioDecoderProvider {
    override val id: String = "jlayer-mp3"
    override val extensions: Set<String> = setOf("mp3")
    override val mimeTypes: Set<String> = setOf("audio/mpeg", "audio/mp3", "audio/x-mp3")

    override fun decode(file: File): PcmDecoder = Mp3Decoder(file)
}
