package org.oncraft.audio.openal.decode

import java.io.File
import java.io.IOException

object DecoderFactory {
    fun open(file: File): PcmDecoder = when (file.extension.lowercase()) {
        "wav" -> WavDecoder(file)
        "mp3" -> Mp3Decoder(file)
        "ogg" -> OggDecoder(file)
        "flac" -> FlacDecoder(file)
        else -> throw IOException("Unsupported audio format: ${file.extension}")
    }
}
