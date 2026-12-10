package org.oncraft.audio.openal.decode

import java.io.File
import java.io.IOException
import org.oncraft.audio.pcm.PcmChunkBuffer
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.PcmFormat
import org.oncraft.audio.pcm.requirePcmChunkSize

internal enum class NativeCodec(val extension: String) {
    MP3("mp3"),
    FLAC("flac"),
}

/**
 * Whole-file native decoder. The native library returns metadata plus
 * interleaved PCM16LE in one payload; this adapter exposes the same [PcmDecoder]
 * contract as the WAV/OGG decoders, so the OpenAL stream code is unchanged.
 */
internal class NativePcmDecoder(
    file: File,
    codec: NativeCodec,
) : PcmDecoder {
    private val pending = PcmChunkBuffer()
    override val format: PcmFormat

    init {
        val payload = when (codec) {
            NativeCodec.MP3 -> NativeAudioCodecs.decodeMp3(file.readBytes())
            NativeCodec.FLAC -> NativeAudioCodecs.decodeFlac(file.readBytes())
        }
        if (payload.size < HEADER_BYTES) {
            throw IOException("Native ${codec.extension} decoder returned a truncated PCM header")
        }
        val sampleRate = leInt(payload, 0)
        val channels = leShort(payload, 4)
        if (sampleRate <= 0) {
            throw IOException("Native ${codec.extension} decoder returned sample rate $sampleRate")
        }
        if (channels !in 1..2) {
            throw IOException("Native ${codec.extension} decoder returned $channels channels")
        }
        val pcm = payload.copyOfRange(HEADER_BYTES, payload.size)
        if (pcm.isEmpty() || pcm.size % 2 != 0) {
            throw IOException("Native ${codec.extension} decoder returned invalid PCM length ${pcm.size}")
        }
        format = PcmFormat(sampleRate, channels)
        pending.append(pcm)
    }

    override fun read(maxBytes: Int): ByteArray? {
        requirePcmChunkSize(maxBytes)
        return pending.read(maxBytes)
    }

    override fun close() = Unit

    private companion object {
        const val HEADER_BYTES = 8

        fun leInt(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or
                ((bytes[offset + 1].toInt() and 0xff) shl 8) or
                ((bytes[offset + 2].toInt() and 0xff) shl 16) or
                ((bytes[offset + 3].toInt() and 0xff) shl 24)

        fun leShort(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }
}
