package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.Disconnect
import org.oncraft.net.NetAuth
import org.oncraft.net.NetCommand
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetEvent
import org.oncraft.net.NetProtocol
import org.oncraft.net.NetProtocolException
import org.oncraft.net.NetRole
import org.oncraft.net.NetSession
import org.oncraft.net.NetSessionState
import org.oncraft.net.Snapshot
import java.util.ArrayDeque

/**
 * Client side of the host-authoritative network mode.
 *
 * [connect] opens a loopback TCP transport, creates a [NetSession] and queues `clientHello`.
 * [poll] drives the handshake (`serverWelcome` -> `clientReady`), stores snapshots and
 * acknowledgements, and surfaces protocol errors. [sendInput] sends one generic command frame.
 *
 * As on the host, sockets live on transport daemon threads; [poll] and [sendInput] do not block.
 * [awaitReady] and [awaitSnapshot] are orchestration helpers used by the demo and tests and are
 * the only members that sleep.
 */
class NetworkClient private constructor(
    val playerId: String,
    private val transport: FramedNetTransport,
    private val session: NetSession,
) : AutoCloseable {
    private val acknowledgementLog = mutableListOf<Long>()
    private val snapshotLog = ArrayDeque<Snapshot>()

    var latestSnapshot: Snapshot? = null
        private set

    var lastError: Throwable? = null
        private set

    /** True once the `serverWelcome` was processed. */
    var connected: Boolean = false
        private set

    /** True once `clientReady` was sent. */
    var ready: Boolean = false
        private set

    var closed: Boolean = false
        private set

    val sessionId: String get() = session.sessionId

    val state: NetSessionState get() = session.state

    /** Session tick, synchronised from the highest received snapshot. */
    val tick: Long get() = session.tick

    val acknowledgements: List<Long> get() = acknowledgementLog.toList()

    val snapshots: List<Snapshot> get() = snapshotLog.toList()

    /**
     * Polls all queued envelopes. Returns the number of events processed.
     * Never blocks; call it from the owner thread.
     */
    fun poll(): Int {
        if (closed) return 0
        var processed = 0
        while (true) {
            when (val received = session.receive()) {
                is Result.Failure -> {
                    lastError = received.error
                    if ((received.error as? NetProtocolException)?.code == NetErrorCode.TRANSPORT_CLOSED) {
                        closed = true
                    }
                    break
                }
                is Result.Success -> {
                    val event = received.value ?: break
                    processed += 1
                    handleEvent(event)
                }
            }
        }
        return processed
    }

    /** Sends one input frame with the current session tick. */
    fun sendInput(commands: List<NetCommand>): Result<NetEnvelope> {
        if (closed) {
            return failure(NetErrorCode.DISCONNECTED, "Client is closed")
        }
        if (!ready) {
            return failure(NetErrorCode.HANDSHAKE_REQUIRED, "Client handshake is not complete")
        }
        return session.sendInput(commands, session.tick)
    }

    /** Gracefully sends `disconnect`, waits for the writer, then closes the socket. */
    fun disconnect(reason: String = "client closing"): Result<Unit> {
        if (closed) return Result.Success(Unit)
        val sent: Result<Unit> = if (session.state == NetSessionState.CONNECTED) {
            when (val envelope = session.send(Disconnect(reason))) {
                is Result.Failure -> envelope
                is Result.Success -> Result.Success(Unit)
            }
        } else {
            Result.Success(Unit)
        }
        transport.awaitFlushed(FLUSH_TIMEOUT_MILLIS)
        close()
        return sent
    }

    /**
     * Polls until the handshake completes or [timeoutMillis] expires.
     *
     * For an in-process host, poll the host in the same loop or from another thread; a remote host
     * advances independently.
     */
    fun awaitReady(timeoutMillis: Long = 5_000L): Boolean {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (!ready && !closed && System.nanoTime() < deadline) {
            poll()
            if (!ready && !closed) Thread.sleep(1)
        }
        return ready
    }

    /** Polls until a snapshot with at least [tick] arrives or [timeoutMillis] expires. */
    fun awaitSnapshot(tick: Long, timeoutMillis: Long = 5_000L): Boolean {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (!closed && System.nanoTime() < deadline) {
            poll()
            val snapshot = latestSnapshot
            if (snapshot != null && snapshot.tick >= tick) return true
            if (!closed) Thread.sleep(1)
        }
        val snapshot = latestSnapshot
        return snapshot != null && snapshot.tick >= tick
    }

    override fun close() {
        if (closed) return
        closed = true
        session.close()
    }

    /**
     * Writes an envelope directly to the transport, bypassing session sequence assignment.
     * Test seam for duplicate/out-of-order coverage; production callers use [sendInput].
     */
    internal fun sendRaw(envelope: NetEnvelope): Result<Unit> {
        if (closed) {
            return failure(NetErrorCode.DISCONNECTED, "Client is closed")
        }
        return transport.send(envelope)
    }

    private fun handleEvent(event: NetEvent) {
        when (event) {
            is NetEvent.Connected -> {
                connected = true
                when (val sent = session.sendReady()) {
                    is Result.Failure -> lastError = sent.error
                    is Result.Success -> ready = true
                }
            }
            is NetEvent.SnapshotReceived -> {
                val snapshot = event.snapshot
                latestSnapshot = snapshot
                if (snapshotLog.size >= MAX_SNAPSHOT_HISTORY) snapshotLog.removeFirst()
                snapshotLog.addLast(snapshot)
                syncTick(snapshot.tick)
            }
            is NetEvent.Acknowledged -> acknowledgementLog += event.sequence
            is NetEvent.Disconnected -> {
                lastError = NetProtocolException(
                    NetErrorCode.DISCONNECTED,
                    "Host disconnected: ${event.reason}",
                )
                connected = false
                ready = false
                closed = true
                session.close()
            }
            is NetEvent.Ready,
            is NetEvent.InputReceived,
            -> {
                lastError = NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Client received a server-only event",
                )
            }
        }
    }

    private fun syncTick(worldTick: Long) {
        val delta = worldTick - session.tick
        if (delta > 0L) {
            when (val advanced = session.tick(delta)) {
                is Result.Failure -> lastError = advanced.error
                is Result.Success -> Unit
            }
        }
    }

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    companion object {
        private const val MAX_SNAPSHOT_HISTORY = 600
        private const val FLUSH_TIMEOUT_MILLIS = 500L

        /**
         * Connects to `host:port`, sends `clientHello` and returns the un-ready client.
         *
         * [transportFactory] defaults to plaintext loopback TCP. Pass `TlsClientTransportFactory`
         * from `:net-tls` for an encrypted connection. [sharedSecret] is sent as the additive
         * `clientHello.authToken` field; `null` sends no token.
         */
        fun connect(
            playerId: String,
            port: Int,
            host: String = TcpServer.LOOPBACK,
            protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            playerName: String = playerId,
            connectTimeoutMillis: Int = 5_000,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            transportFactory: NetClientTransportFactory = PlaintextNetTransportFactory,
            sharedSecret: String? = null,
        ): Result<NetworkClient> {
            if (playerId.isBlank()) {
                return Result.Failure(
                    NetProtocolException(NetErrorCode.INVALID_FIELD, "playerId must not be blank"),
                )
            }
            if (sharedSecret != null) {
                when (val token = NetAuth.validateRequiredToken(sharedSecret)) {
                    is Result.Failure -> return token
                    is Result.Success -> Unit
                }
            }
            val transport = when (
                val opened = transportFactory.connect(
                    host = host,
                    port = port,
                    connectTimeoutMillis = connectTimeoutMillis,
                    maxFrameBytes = maxFrameBytes,
                )
            ) {
                is Result.Failure -> return opened
                is Result.Success -> opened.value
            }
            val session = NetSession(
                transport = transport,
                role = NetRole.CLIENT,
                playerId = playerId,
                protocolVersion = protocolVersion,
                playerName = playerName,
                baseSeed = 0L,
                sessionIdPrefix = "client",
                authToken = sharedSecret,
            )
            when (val hello = session.connect(protocolVersion)) {
                is Result.Failure -> {
                    transport.close()
                    return hello
                }
                is Result.Success -> Unit
            }
            return Result.Success(NetworkClient(playerId, transport, session))
        }
    }
}
