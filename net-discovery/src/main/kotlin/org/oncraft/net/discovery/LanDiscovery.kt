package org.oncraft.net.discovery

import org.oncraft.core.errors.Result
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Listens for [RoomAdvertisement] datagrams and reports every distinct room once.
 *
 * [collect] is caller-driven and blocking for at most the supplied timeout; it uses a monotonic
 * clock for that deadline only. The listener accepts unrelated UDP traffic on the same port:
 * datagrams with a wrong magic, schema version, type or malformed JSON are silently ignored.
 *
 * Discovery is unauthenticated and spoofable by design (it is plain UDP on a LAN). Treat a
 * [DiscoveredRoom] as a hint, then perform the real TLS/auth handshake with
 * [org.oncraft.net.mode.NetworkClient] before trusting the host.
 */
class LanDiscovery private constructor(
    private val socket: DatagramSocket,
) : AutoCloseable {

    /** Actual bound UDP port. Useful when [open] was called with `0`. */
    val port: Int get() = socket.localPort

    /**
     * Blocks for up to [timeoutMillis] and reports each distinct `name + host + gamePort` once.
     * Returns the number of distinct rooms. A timeout with no datagrams is a successful `0`.
     */
    fun collect(
        timeoutMillis: Int,
        onRoom: (DiscoveredRoom) -> Unit = {},
    ): Result<Int> {
        if (timeoutMillis <= 0) {
            return Result.Failure(
                NetProtocolException(
                    NetErrorCode.INVALID_FIELD,
                    "timeoutMillis must be > 0, got $timeoutMillis",
                ),
            )
        }
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        val seen = LinkedHashSet<String>()
        val buffer = ByteArray(LanBeacon.MAX_DATAGRAM_BYTES + 1)
        while (true) {
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000L
            if (remainingMillis <= 0L) break
            socket.soTimeout = remainingMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                break
            } catch (error: IOException) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.TRANSPORT_IO,
                        "Failed to receive discovery datagram: ${error.message}",
                        error,
                    ),
                )
            }
            if (packet.length > LanBeacon.MAX_DATAGRAM_BYTES) continue
            val room = DiscoveryCodec.decode(buffer.copyOf(packet.length)) ?: continue
            val host = packet.address.hostAddress
            val key = "$host:${room.gamePort}:${room.name}"
            if (!seen.add(key)) continue
            onRoom(
                DiscoveredRoom(
                    name = room.name,
                    host = host,
                    gamePort = room.gamePort,
                    players = room.players,
                    maxPlayers = room.maxPlayers,
                    tls = room.tls,
                    authRequired = room.authRequired,
                ),
            )
        }
        return Result.Success(seen.size)
    }

    override fun close() {
        socket.close()
    }

    companion object {
        /**
         * Binds a UDP listener. [port] `0` asks the OS for an ephemeral port; the default
         * [LanBeacon.DEFAULT_PORT] receives broadcast announcements from the LAN.
         */
        fun open(port: Int = LanBeacon.DEFAULT_PORT): Result<LanDiscovery> {
            if (port !in 0..65_535) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "UDP port must be in 0..65535, got $port",
                    ),
                )
            }
            return try {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                Result.Success(LanDiscovery(socket))
            } catch (error: IOException) {
                Result.Failure(
                    NetProtocolException(
                        NetErrorCode.TRANSPORT_IO,
                        "Failed to bind discovery listener on 0.0.0.0:$port: " +
                            error.message,
                        error,
                    ),
                )
            }
        }
    }
}
