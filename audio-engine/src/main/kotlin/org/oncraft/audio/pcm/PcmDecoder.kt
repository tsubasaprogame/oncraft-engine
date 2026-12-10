package org.oncraft.audio.pcm

data class PcmFormat(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int = 16,
)

/**
 * Backend-independent signed 16-bit little-endian interleaved PCM stream.
 *
 * Decoders are provided by [AudioDecoderProvider] implementations. The default
 * providers live in `:audio-openal` (WAV/OGG); optional providers can live in
 * separate modules and are discovered with [java.util.ServiceLoader].
 */
interface PcmDecoder : AutoCloseable {
    val format: PcmFormat

    /** Returns signed 16-bit little-endian interleaved PCM; null means EOF. */
    fun read(maxBytes: Int): ByteArray?

    override fun close()
}

/** Accumulates decoded PCM until a caller-sized chunk can be returned. */
class PcmChunkBuffer {
    private var data = ByteArray(0)
    private var offset = 0

    fun append(source: ByteArray, length: Int = source.size) {
        require(length >= 0 && length <= source.size)
        if (length == 0) return
        val remaining = data.size - offset
        val combined = ByteArray(remaining + length)
        System.arraycopy(data, offset, combined, 0, remaining)
        System.arraycopy(source, 0, combined, remaining, length)
        data = combined
        offset = 0
    }

    fun read(maxBytes: Int): ByteArray? {
        val available = data.size - offset
        if (available == 0) return null
        val size = minOf(maxBytes, available)
        val result = data.copyOfRange(offset, offset + size)
        offset += size
        if (offset == data.size) {
            data = ByteArray(0)
            offset = 0
        }
        return result
    }
}

fun requirePcmChunkSize(maxBytes: Int) {
    require(maxBytes >= 2 && maxBytes % 2 == 0) { "PCM chunk size must be positive and even" }
}
