package org.oncraft.audio.codecs.lgpl

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import org.jflac.FLACDecoder
import org.oncraft.audio.pcm.PcmChunkBuffer
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.PcmFormat
import org.oncraft.audio.pcm.requirePcmChunkSize

/**
 * FLAC decoder backed by jFLAC (LGPL-2.1).
 *
 * This class must stay inside the optional `:audio-codecs-lgpl` module: the
 * default permissive distribution must not compile or load it.
 */
class FlacDecoder(file: File) : PcmDecoder {
    private val input = FileInputStream(file).buffered()
    private val decoder = FLACDecoder(input)
    private val pending = PcmChunkBuffer()
    override lateinit var format: PcmFormat
        private set

    private var sourceBits = 0
    private var closed = false

    init {
        try {
            val info = decoder.readStreamInfo()
            if (info.channels !in 1..2 || info.sampleRate <= 0 || info.bitsPerSample !in setOf(16, 24)) {
                throw IOException("Unsupported FLAC format")
            }
            sourceBits = info.bitsPerSample
            format = PcmFormat(info.sampleRate, info.channels)
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    override fun read(maxBytes: Int): ByteArray? {
        requirePcmChunkSize(maxBytes)
        check(!closed) { "Decoder is closed" }
        while (true) {
            pending.read(maxBytes)?.let { return it }
            val frame = decoder.readNextFrame() ?: return null
            val decoded = decoder.decodeFrame(frame, null)
            val data = decoded.data
            val length = decoded.len
            val bytesPerSample = sourceBits / 8
            if (length % bytesPerSample != 0) throw IOException("Truncated FLAC PCM sample")
            if (sourceBits == 16) {
                pending.append(data, length)
            } else {
                val output = ByteArray(length / 3 * 2)
                for (source in 0 until length / 3) {
                    output[source * 2] = data[source * 3 + 1]
                    output[source * 2 + 1] = data[source * 3 + 2]
                }
                pending.append(output)
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        input.close()
    }
}
