package org.oncraft.audio.openal.decode

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.PcmFormat
import org.oncraft.audio.pcm.requirePcmChunkSize

class WavDecoder(file: File) : PcmDecoder {
    private val input = RandomAccessFile(file, "r")
    override lateinit var format: PcmFormat
        private set

    private var sourceBits = 0
    private var remaining = 0L
    private var closed = false

    init {
        try {
            parseRiff()
        } catch (error: Exception) {
            input.close()
            throw error
        }
    }

    override fun read(maxBytes: Int): ByteArray? {
        requirePcmChunkSize(maxBytes)
        check(!closed) { "Decoder is closed" }
        if (remaining == 0L) return null
        val bytesPerSample = sourceBits / 8
        val requested = (maxBytes / 2) * bytesPerSample
        val size = minOf(requested.toLong(), remaining).toInt()
        val source = ByteArray(size)
        input.readFully(source)
        remaining -= size
        return when (sourceBits) {
            16 -> source
            24 -> ByteArray(size / 3 * 2).also { output ->
                for (sample in 0 until size / 3) {
                    output[sample * 2] = source[sample * 3 + 1]
                    output[sample * 2 + 1] = source[sample * 3 + 2]
                }
            }
            else -> ByteArray(size * 2).also { output ->
                source.forEachIndexed { index, sample ->
                    val converted = (sample.toInt() and 0xff) - 128
                    output[index * 2] = 0
                    output[index * 2 + 1] = converted.toByte()
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        input.close()
    }

    private fun parseRiff() {
        val header = ByteArray(12)
        input.readFully(header)
        if (!header.matches(0, "RIFF") || !header.matches(8, "WAVE")) {
            throw IOException("Invalid WAV RIFF header")
        }

        var parsedFormat: PcmFormat? = null
        while (input.filePointer + 8 <= input.length()) {
            val chunkId = ByteArray(4)
            input.readFully(chunkId)
            val chunkSize = readLeInt()
            val chunkStart = input.filePointer
            when (String(chunkId, Charsets.US_ASCII)) {
                "fmt " -> {
                    if (chunkSize < 16L) throw IOException("Invalid WAV fmt chunk")
                    val fmt = ByteArray(16)
                    input.readFully(fmt)
                    val encoding = fmt.leShort(0)
                    val channels = fmt.leShort(2)
                    val sampleRate = fmt.leInt(4)
                    val bits = fmt.leShort(14)
                    if (encoding != 1 || channels !in 1..2 || sampleRate <= 0 || bits !in setOf(8, 16, 24)) {
                        throw IOException("Unsupported WAV PCM format")
                    }
                    parsedFormat = PcmFormat(sampleRate, channels)
                    sourceBits = bits
                }
                "data" -> {
                    val currentFormat = parsedFormat ?: throw IOException("WAV data precedes fmt chunk")
                    if (chunkSize <= 0L || chunkSize > input.length() - chunkStart) {
                        throw IOException("Invalid WAV data chunk")
                    }
                    if (chunkSize % (sourceBits / 8) != 0L) throw IOException("Truncated WAV PCM sample")
                    format = currentFormat
                    remaining = chunkSize
                    return
                }
            }
            skipFully(chunkStart + chunkSize + (chunkSize and 1L))
        }
        throw IOException("WAV data chunk not found")
    }

    private fun readLeInt(): Long {
        val bytes = ByteArray(4)
        input.readFully(bytes)
        return (bytes[0].toInt() and 0xff).toLong() or
            ((bytes[1].toInt() and 0xff).toLong() shl 8) or
            ((bytes[2].toInt() and 0xff).toLong() shl 16) or
            ((bytes[3].toInt() and 0xff).toLong() shl 24)
    }

    private fun skipFully(target: Long) {
        while (input.filePointer < target) {
            val skipped = input.skipBytes((target - input.filePointer).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            if (skipped <= 0) {
                if (input.read() == -1) throw IOException("Truncated WAV chunk")
            }
        }
    }
}

private fun ByteArray.matches(offset: Int, text: String): Boolean {
    val expected = text.toByteArray(Charsets.US_ASCII)
    return expected.indices.all { this[offset + it] == expected[it] }
}

private fun ByteArray.leShort(offset: Int): Int =
    (this[offset].toInt() and 0xff) or ((this[offset + 1].toInt() and 0xff) shl 8)

private fun ByteArray.leInt(offset: Int): Int =
    (this[offset].toInt() and 0xff) or
        ((this[offset + 1].toInt() and 0xff) shl 8) or
        ((this[offset + 2].toInt() and 0xff) shl 16) or
        ((this[offset + 3].toInt() and 0xff) shl 24)
