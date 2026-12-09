package org.oncraft.forza.telemetry

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.Path

data class ForzaRecordingResult(
    val frames: Int,
    val rejectedPackets: Int,
    val bytes: Long,
    val durationMillis: Long,
)

/**
 * Blocking recorder for Forza Horizon "Data Out" UDP packets.
 *
 * There is no background daemon: [record] owns the socket until the optional duration expires,
 * [close] is called or [shouldStop] returns true, then writes the JSONL file. The CLI only uses
 * this when the user explicitly passes `--udp`.
 */
class ForzaUdpRecorder(
    private val port: Int,
    private val game: String = "FH5",
) : AutoCloseable {
    init {
        require(port in 1..65_535) { "UDP port must be in 1..65535" }
    }

    private var socket: DatagramSocket? = null
    private var closed = false

    fun record(
        out: Path,
        durationMillis: Long? = null,
        shouldStop: () -> Boolean = { false },
        onReady: (() -> Unit)? = null,
    ): ForzaRecordingResult {
        require(durationMillis == null || durationMillis > 0L) {
            "durationMillis must be positive when present"
        }
        check(!closed) { "ForzaUdpRecorder is closed" }

        val absolute = out.toAbsolutePath()
        absolute.parent?.let { Files.createDirectories(it) }
        val started = System.nanoTime()
        val recorderSocket = DatagramSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(this@ForzaUdpRecorder.port))
            soTimeout = 500
        }
        socket = recorderSocket
        onReady?.invoke()

        var frames = 0
        var rejected = 0
        var bytes = 0L
        Files.newBufferedWriter(absolute).use { writer ->
            val buffer = ByteArray(ForzaPacketParser.PACKET_BYTES + 64)
            while (!closed && !shouldStop()) {
                if (durationMillis != null) {
                    val elapsed = (System.nanoTime() - started) / 1_000_000L
                    if (elapsed >= durationMillis) break
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    recorderSocket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: SocketException) {
                    break
                }
                val length = packet.length
                bytes += length
                val payload = buffer.copyOf(length)
                when (val result = ForzaPacketParser.parse(payload)) {
                    is ForzaPacketResult.Rejected -> rejected++
                    is ForzaPacketResult.Parsed -> {
                        writer.write(ForzaCoachJson.encodeLine(ForzaFrame.fromPacket(result.packet, game)))
                        writer.newLine()
                        frames++
                    }
                }
            }
        }

        return ForzaRecordingResult(
            frames = frames,
            rejectedPackets = rejected,
            bytes = bytes,
            durationMillis = (System.nanoTime() - started) / 1_000_000L,
        )
    }

    override fun close() {
        closed = true
        socket?.close()
        socket = null
    }
}
