package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetJson
import org.oncraft.net.NetProtocolException
import java.io.InputStream
import java.io.OutputStream

/**
 * Length-prefixed frame codec used by the loopback TCP transport.
 *
 * Wire format:
 *
 * ```text
 * frame := payload_len u32 big-endian | payload[payload_len]
 * payload := compact UTF-8 JSON encoded by [NetJson]
 * ```
 *
 * A frame with a zero length payload, a declared length above [maxFrameBytes], or a body that
 * ends before the declared length is invalid. The reader never allocates a body for a rejected
 * length, so a hostile header cannot force an 8 MiB allocation beyond the configured cap.
 *
 * The codec is pure and synchronous: it reads no clock and starts no thread.
 */
object NetFrames {
    /** Size of the unsigned 32-bit big-endian length prefix. */
    const val LENGTH_BYTES: Int = 4

    /** Hard upper bound for one JSON payload. */
    const val MAX_FRAME_BYTES: Int = 8 * 1024 * 1024

    /** Encodes [envelope] as one complete frame. */
    fun encode(
        envelope: NetEnvelope,
        maxFrameBytes: Int = MAX_FRAME_BYTES,
    ): Result<ByteArray> {
        require(maxFrameBytes > 0) { "maxFrameBytes must be > 0" }
        val json = when (val encoded = NetJson.encodeBytes(envelope)) {
            is Result.Failure -> return encoded
            is Result.Success -> encoded.value
        }
        if (json.size > maxFrameBytes) {
            return failure(
                NetErrorCode.FRAME_TOO_LARGE,
                "Frame payload ${json.size} exceeds limit $maxFrameBytes bytes",
            )
        }
        val frame = ByteArray(LENGTH_BYTES + json.size)
        frame[0] = (json.size ushr 24).toByte()
        frame[1] = (json.size ushr 16).toByte()
        frame[2] = (json.size ushr 8).toByte()
        frame[3] = json.size.toByte()
        System.arraycopy(json, 0, frame, LENGTH_BYTES, json.size)
        return Result.Success(frame)
    }

    /** Encodes and writes one frame. Flushes the stream. */
    fun write(
        output: OutputStream,
        envelope: NetEnvelope,
        maxFrameBytes: Int = MAX_FRAME_BYTES,
    ): Result<Unit> {
        val frame = when (val encoded = encode(envelope, maxFrameBytes)) {
            is Result.Failure -> return encoded
            is Result.Success -> encoded.value
        }
        return try {
            output.write(frame)
            output.flush()
            Result.Success(Unit)
        } catch (error: Exception) {
            Result.Failure(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "Failed to write network frame: ${error.message}",
                    error,
                ),
            )
        }
    }

    /**
     * Reads one frame.
     *
     * Returns `null` on a clean end of stream at a frame boundary. A partial header or payload
     * fails with [NetErrorCode.FRAME_TRUNCATED]; a declared length above [maxFrameBytes] fails
     * with [NetErrorCode.FRAME_TOO_LARGE] before the body is allocated. Malformed JSON is
     * reported by [NetJson] with its usual stable codes.
     */
    fun read(
        input: InputStream,
        maxFrameBytes: Int = MAX_FRAME_BYTES,
    ): Result<NetEnvelope?> {
        require(maxFrameBytes > 0) { "maxFrameBytes must be > 0" }
        val header = ByteArray(LENGTH_BYTES)
        val headerRead = try {
            readFully(input, header, 0, LENGTH_BYTES)
        } catch (error: Exception) {
            return ioFailure(error)
        }
        if (headerRead == 0) return Result.Success(null)
        if (headerRead < LENGTH_BYTES) {
            return failure(
                NetErrorCode.FRAME_TRUNCATED,
                "Truncated network frame header: $headerRead of $LENGTH_BYTES bytes",
            )
        }
        val length = declaredLength(header)
        if (length == 0L) {
            return failure(NetErrorCode.INVALID_JSON, "Network frame payload must not be empty")
        }
        if (length > maxFrameBytes) {
            return failure(
                NetErrorCode.FRAME_TOO_LARGE,
                "Frame declares $length bytes, limit is $maxFrameBytes",
            )
        }
        val body = ByteArray(length.toInt())
        val bodyRead = try {
            readFully(input, body, 0, body.size)
        } catch (error: Exception) {
            return ioFailure(error)
        }
        if (bodyRead < body.size) {
            return failure(
                NetErrorCode.FRAME_TRUNCATED,
                "Truncated network frame payload: $bodyRead of ${body.size} bytes",
            )
        }
        return NetJson.decodeBytes(body)
    }

    /** Decodes one complete frame produced by [encode]. */
    fun decode(
        frame: ByteArray,
        maxFrameBytes: Int = MAX_FRAME_BYTES,
    ): Result<NetEnvelope> {
        require(maxFrameBytes > 0) { "maxFrameBytes must be > 0" }
        if (frame.size < LENGTH_BYTES) {
            return failure(
                NetErrorCode.FRAME_TRUNCATED,
                "Truncated network frame: ${frame.size} of $LENGTH_BYTES header bytes",
            )
        }
        val length = declaredLength(frame)
        if (length == 0L) {
            return failure(NetErrorCode.INVALID_JSON, "Network frame payload must not be empty")
        }
        if (length > maxFrameBytes) {
            return failure(
                NetErrorCode.FRAME_TOO_LARGE,
                "Frame declares $length bytes, limit is $maxFrameBytes",
            )
        }
        val expected = LENGTH_BYTES.toLong() + length
        if (frame.size.toLong() != expected) {
            return failure(
                NetErrorCode.FRAME_TRUNCATED,
                "Frame declares $length payload bytes but carries ${frame.size - LENGTH_BYTES}",
            )
        }
        return NetJson.decodeBytes(frame.copyOfRange(LENGTH_BYTES, frame.size))
    }

    private fun declaredLength(header: ByteArray): Long {
        var value = 0L
        for (index in 0 until LENGTH_BYTES) {
            value = (value shl 8) or (header[index].toLong() and 0xFF)
        }
        return value
    }

    private fun readFully(
        input: InputStream,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        var read = 0
        while (read < length) {
            val next = input.read(buffer, offset + read, length - read)
            if (next < 0) break
            if (next == 0) {
                val single = input.read()
                if (single < 0) break
                buffer[offset + read] = single.toByte()
                read += 1
            } else {
                read += next
            }
        }
        return read
    }

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    private fun ioFailure(error: Exception): Result.Failure = Result.Failure(
        NetProtocolException(
            NetErrorCode.TRANSPORT_IO,
            "Failed to read network frame: ${error.message}",
            error,
        ),
    )
}
