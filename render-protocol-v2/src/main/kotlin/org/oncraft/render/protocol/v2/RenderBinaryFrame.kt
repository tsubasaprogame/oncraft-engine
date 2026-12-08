package org.oncraft.render.protocol.v2

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Frozen schema v2 binary framing:
 *
 * ```
 * frame   := magic[4] = "OC2\0" | payload_len u32 big-endian | payload[payload_len]
 * payload := protobuf oncraft.render.v2.RenderEnvelope
 * ```
 *
 * No compression, no checksums. A frame with a zero-length payload is invalid;
 * payloads above [MAX_PAYLOAD_BYTES] are rejected before allocation.
 */
object RenderBinaryFrame {
    val MAGIC: ByteArray = byteArrayOf(0x4F, 0x43, 0x32, 0x00)
    const val HEADER_BYTES: Int = 8
    const val MAX_PAYLOAD_BYTES: Int = 8 * 1024 * 1024

    /** Encodes one frame. Payload must be non-empty and within the limit. */
    fun encode(payload: ByteArray): ByteArray {
        require(payload.isNotEmpty()) { "Render frame payload must not be empty" }
        require(payload.size <= MAX_PAYLOAD_BYTES) {
            "Render frame payload ${payload.size} exceeds $MAX_PAYLOAD_BYTES bytes"
        }
        return ByteBuffer.allocate(HEADER_BYTES + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(payload.size)
            .put(payload)
            .array()
    }

    fun write(output: OutputStream, payload: ByteArray) {
        output.write(encode(payload))
        output.flush()
    }

    /**
     * Reads one frame from [input].
     *
     * @return the payload, or `null` on a clean end of stream at a frame
     *   boundary. A partial header or payload throws [Truncated].
     */
    fun read(input: InputStream, maxPayloadBytes: Int = MAX_PAYLOAD_BYTES): ByteArray? {
        val header = ByteArray(HEADER_BYTES)
        var read = 0
        while (read < HEADER_BYTES) {
            val next = input.read(header, read, HEADER_BYTES - read)
            if (next < 0) {
                if (read == 0) return null
                throw Truncated("Truncated render frame header: $read of $HEADER_BYTES bytes")
            }
            read += next
        }

        for (index in MAGIC.indices) {
            if (header[index] != MAGIC[index]) {
                throw BadMagic(header.copyOfRange(0, MAGIC.size))
            }
        }

        val length = ByteBuffer.wrap(header, MAGIC.size, 4)
            .order(ByteOrder.BIG_ENDIAN)
            .int
            .toLong() and 0xFFFF_FFFFL
        if (length == 0L) throw ZeroLength
        if (length > maxPayloadBytes) throw TooLarge(length)

        val payload = ByteArray(length.toInt())
        var offset = 0
        while (offset < payload.size) {
            val next = input.read(payload, offset, payload.size - offset)
            if (next < 0) {
                throw Truncated("Truncated render frame payload: $offset of ${payload.size} bytes")
            }
            offset += next
        }
        return payload
    }

    /** Thrown for malformed frames. The connection is not recoverable. */
    sealed class FrameException(message: String) : Exception(message)

    class BadMagic(val found: ByteArray) : FrameException(
        "Bad render frame magic: ${found.joinToString(" ") { "0x%02X".format(it) }}",
    )

    data object ZeroLength : FrameException("Render frame payload length must not be zero")

    class TooLarge(val bytes: Long) : FrameException(
        "Render frame payload $bytes exceeds $MAX_PAYLOAD_BYTES bytes",
    )

    class Truncated(message: String) : FrameException(message)

    /** Convenience for callers that need an EOFException shape. */
    internal fun requirePayload(input: InputStream): ByteArray =
        read(input) ?: throw EOFException("End of stream before a render frame")
}
