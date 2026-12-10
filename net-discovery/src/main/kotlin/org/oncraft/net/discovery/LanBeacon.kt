package org.oncraft.net.discovery

import org.oncraft.core.errors.Result
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

/**
 * Sends one unauthenticated room announcement per [announce] call.
 *
 * Announcements are fire-and-forget UDP datagrams; there is no handshake, retry or acknowledgement.
 * A host typically calls [announce] every second or two from its own orchestration loop. Discovery
 * never carries the shared secret, certificates or world state.
 */
class LanBeacon private constructor(
    private val socket: DatagramSocket,
) : AutoCloseable {

    /** Sends [room] to [target]. The datagram size is bounded before it reaches the socket. */
    fun announce(
        room: RoomAdvertisement,
        target: InetSocketAddress = broadcastTarget(),
    ): Result<Unit> {
        val bytes = DiscoveryCodec.encode(room)
        if (bytes.size > MAX_DATAGRAM_BYTES) {
            return failure(
                "Discovery datagram is ${bytes.size} bytes, maximum is $MAX_DATAGRAM_BYTES",
            )
        }
        return try {
            socket.send(DatagramPacket(bytes, bytes.size, target))
            Result.Success(Unit)
        } catch (error: IOException) {
            failure("Failed to send discovery datagram: ${error.message}", error)
        }
    }

    override fun close() {
        socket.close()
    }

    companion object {
        /** Default UDP port used by both the beacon and the listener. */
        const val DEFAULT_PORT: Int = 47470

        /** Upper bound for one discovery datagram; larger payloads are rejected locally. */
        const val MAX_DATAGRAM_BYTES: Int = 2_048

        /** Opens an ephemeral UDP socket with broadcast enabled. */
        fun open(): Result<LanBeacon> = try {
            val socket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(0))
            }
            Result.Success(LanBeacon(socket))
        } catch (error: IOException) {
            failure("Failed to open discovery beacon: ${error.message}", error)
        }

        /** Limited-broadcast target for [DEFAULT_PORT] or an explicit port. */
        fun broadcastTarget(port: Int = DEFAULT_PORT): InetSocketAddress {
            require(port in 1..65_535) { "port must be in 1..65535, got $port" }
            return InetSocketAddress("255.255.255.255", port)
        }

        private fun failure(message: String, cause: Throwable? = null): Result.Failure =
            Result.Failure(NetProtocolException(NetErrorCode.TRANSPORT_IO, message, cause))
    }
}
