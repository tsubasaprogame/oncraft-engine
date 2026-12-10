package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.InputFrame
import org.oncraft.net.NetCommand
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetJson
import org.oncraft.net.NetPayloadType
import org.oncraft.net.NetProtocol
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetFramesTest {

    @Test
    fun `frame round-trips one envelope`() {
        val envelope = envelope(sequence = 3, tick = 7)
        val frame = NetFrames.encode(envelope).getOrThrow()

        assertEquals(NetFrames.LENGTH_BYTES + NetJson.encodeBytes(envelope).getOrThrow().size, frame.size)
        assertEquals(envelope, NetFrames.decode(frame).getOrThrow())
        assertEquals(envelope, NetFrames.read(ByteArrayInputStream(frame)).getOrThrow())
    }

    @Test
    fun `one-byte fragmented reads still produce complete frames`() {
        val frames = (0L..2L).map { NetFrames.encode(envelope(sequence = it, tick = it)).getOrThrow() }
        val stream = ChunkedInputStream(concatenate(frames), chunkSize = 1)

        for (expected in 0L..2L) {
            assertEquals(expected, NetFrames.read(stream).getOrThrow()!!.sequence)
        }
        assertNull(NetFrames.read(stream).getOrThrow())
    }

    @Test
    fun `coalesced frames are read one by one in order`() {
        val frames = (0L..3L).map { NetFrames.encode(envelope(sequence = it, tick = it)).getOrThrow() }
        val stream = ByteArrayInputStream(concatenate(frames))

        for (expected in 0L..3L) {
            assertEquals(expected, NetFrames.read(stream).getOrThrow()!!.sequence)
        }
        assertNull(NetFrames.read(stream).getOrThrow())
    }

    @Test
    fun `declared oversize frame is rejected before its body is read`() {
        val declared = NetFrames.MAX_FRAME_BYTES + 1
        val header = byteArrayOf(
            (declared ushr 24).toByte(),
            (declared ushr 16).toByte(),
            (declared ushr 8).toByte(),
            declared.toByte(),
        )

        assertEquals(NetErrorCode.FRAME_TOO_LARGE, failureCode(NetFrames.read(ByteArrayInputStream(header))))
    }

    @Test
    fun `encode rejects a payload above the configured frame limit`() {
        val envelope = envelope(sequence = 0, tick = 0)
        assertEquals(NetErrorCode.FRAME_TOO_LARGE, failureCode(NetFrames.encode(envelope, maxFrameBytes = 8)))
    }

    @Test
    fun `truncated header is rejected`() {
        val frame = NetFrames.encode(envelope()).getOrThrow()
        assertEquals(
            NetErrorCode.FRAME_TRUNCATED,
            failureCode(NetFrames.read(ByteArrayInputStream(frame.copyOfRange(0, 2)))),
        )
    }

    @Test
    fun `truncated body is rejected`() {
        val frame = NetFrames.encode(envelope()).getOrThrow()
        assertEquals(
            NetErrorCode.FRAME_TRUNCATED,
            failureCode(NetFrames.read(ByteArrayInputStream(frame.copyOfRange(0, frame.size - 3)))),
        )
    }

    @Test
    fun `zero length and mismatched frames are rejected`() {
        assertEquals(
            NetErrorCode.INVALID_JSON,
            failureCode(NetFrames.read(ByteArrayInputStream(byteArrayOf(0, 0, 0, 0)))),
        )
        val frame = NetFrames.encode(envelope()).getOrThrow()
        assertEquals(
            NetErrorCode.FRAME_TRUNCATED,
            failureCode(NetFrames.decode(frame + byteArrayOf(0))),
        )
    }

    @Test
    fun `malformed JSON inside a valid frame keeps the JSON error code`() {
        val body = "{\"schemaVersion\":1}".toByteArray(Charsets.UTF_8)
        val frame = byteArrayOf(
            (body.size ushr 24).toByte(),
            (body.size ushr 16).toByte(),
            (body.size ushr 8).toByte(),
            body.size.toByte(),
        ) + body

        val code = failureCode(NetFrames.read(ByteArrayInputStream(frame)))
        assertTrue(
            code == NetErrorCode.MISSING_FIELD || code == NetErrorCode.INVALID_JSON,
            "unexpected code $code",
        )
    }

    @Test
    fun `encoded frame bytes are stable`() {
        val first = NetFrames.encode(envelope(sequence = 9, tick = 4)).getOrThrow()
        val second = NetFrames.encode(envelope(sequence = 9, tick = 4)).getOrThrow()
        assertContentEquals(first, second)
    }

    private fun envelope(sequence: Long = 0L, tick: Long = 0L): NetEnvelope = NetEnvelope(
        schemaVersion = NetProtocol.CURRENT_VERSION,
        type = NetPayloadType.INPUT_FRAME,
        sessionId = "session-1",
        playerId = "player-1",
        sequence = sequence,
        tick = tick,
        payload = InputFrame(
            tick = tick,
            sequence = sequence,
            commands = listOf(NetCommand("thrust", mapOf("amount" to "1"))),
        ),
    )

    private fun concatenate(frames: List<ByteArray>): ByteArray {
        var size = 0
        frames.forEach { size += it.size }
        val result = ByteArray(size)
        var offset = 0
        frames.forEach {
            System.arraycopy(it, 0, result, offset, it.size)
            offset += it.size
        }
        return result
    }

    /** Returns at most [chunkSize] bytes per read to simulate TCP fragmentation. */
    private class ChunkedInputStream(
        private val data: ByteArray,
        private val chunkSize: Int,
    ) : InputStream() {
        private var position = 0

        override fun read(): Int =
            if (position < data.size) data[position++].toInt() and 0xFF else -1

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) return -1
            val count = minOf(length, chunkSize, data.size - position)
            System.arraycopy(data, position, buffer, offset, count)
            position += count
            return count
        }
    }
}
