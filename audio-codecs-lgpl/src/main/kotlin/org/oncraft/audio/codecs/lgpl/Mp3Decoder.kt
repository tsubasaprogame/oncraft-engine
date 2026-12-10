package org.oncraft.audio.codecs.lgpl

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import org.oncraft.audio.pcm.PcmChunkBuffer
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.PcmFormat
import org.oncraft.audio.pcm.requirePcmChunkSize

/**
 * MP3 decoder backed by JLayer (LGPL-2.1).
 *
 * This class must stay inside the optional `:audio-codecs-lgpl` module: the
 * default permissive distribution must not compile or load it.
 */
class Mp3Decoder(file: File) : PcmDecoder {
    private val input = FileInputStream(file).buffered()
    private val bitstream = Bitstream(input)
    private val decoder = Decoder()
    private val pending = PcmChunkBuffer()
    override lateinit var format: PcmFormat
        private set

    private var closed = false

    init {
        try {
            val first = decodeFrame() ?: throw IOException("MP3 contains no decodable frames")
            format = PcmFormat(first.sampleFrequency, first.channelCount)
            append(first)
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
            val frame = decodeFrame() ?: return null
            append(frame)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            bitstream.close()
        } finally {
            input.close()
        }
    }

    private fun decodeFrame(): SampleBuffer? {
        val header = bitstream.readFrame() ?: return null
        return try {
            decoder.decodeFrame(header, bitstream) as SampleBuffer
        } finally {
            bitstream.closeFrame()
        }
    }

    private fun append(buffer: SampleBuffer) {
        val samples = buffer.buffer
        val bytes = ByteArray(buffer.bufferLength * 2)
        for (index in 0 until buffer.bufferLength) {
            val sample = samples[index].toInt() and 0xffff
            bytes[index * 2] = (sample and 0xff).toByte()
            bytes[index * 2 + 1] = (sample ushr 8).toByte()
        }
        pending.append(bytes)
    }
}
