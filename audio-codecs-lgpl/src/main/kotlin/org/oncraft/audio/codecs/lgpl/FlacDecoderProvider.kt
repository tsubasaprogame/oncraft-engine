package org.oncraft.audio.codecs.lgpl

import java.io.File
import org.oncraft.audio.pcm.AudioDecoderProvider
import org.oncraft.audio.pcm.PcmDecoder

/** Optional FLAC provider backed by jFLAC (LGPL-2.1). Not in the default distribution. */
class FlacDecoderProvider : AudioDecoderProvider {
    override val id: String = "jflac-flac"
    override val extensions: Set<String> = setOf("flac")
    override val mimeTypes: Set<String> = setOf("audio/flac", "audio/x-flac")

    override fun decode(file: File): PcmDecoder = FlacDecoder(file)
}
