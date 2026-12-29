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
import org.oncraft.net.PocketEventsPage
import org.oncraft.net.PocketEventsRequest
import org.oncraft.net.PocketEventsScope
import org.oncraft.net.Snapshot
import java.util.ArrayDeque

/**
 * Client side of the host-authoritative network mode.
 *
 * [connect] opens a framed TCP transport, creates a [NetSession] and queues `clientHello`.
 * [poll] drives the handshake (`serverWelcome` -> `clientReady`), stores snapshots and
 * acknowledgements, supervises the optional heartbeat and surfaces protocol errors. [sendInput]
 * sends one generic command frame.
 *
 * With a [ReconnectPolicy], a transport failure (including a missed heartbeat) no longer closes
 * the client. A daemon retry worker reconnects under the same [playerId] in the background, so a
 * 60 Hz caller loop is never blocked by a dead peer; [poll] installs the new session, performs the
 * normal handshake and accepts input again. A fresh session id is expected: the host recognises
 * the player by id and keeps its world state for the configured grace window.
 *
 * As on the host, sockets live on transport daemon threads; [poll] and [sendInput] do not block.
 * [awaitReady] and [awaitSnapshot] are orchestration helpers used by the demo and tests and are
 * the only members that sleep. Heartbeat time is wall-clock based because it supervises a socket,
 * not the deterministic simulation; [clockMillis] is injectable for tests.
 */
class NetworkClient private constructor(
    val playerId: String,
    private val spec: ConnectionSpec,
    private val reconnectPolicy: ReconnectPolicy?,
    private val heartbeat: HeartbeatOptions?,
    private val clockMillis: () -> Long,
    private var transport: FramedNetTransport,
    private var session: NetSession,
) : AutoCloseable {
    /** True when this client asked the host to join as a read-only observer. */
    val spectator: Boolean get() = spec.spectator
    private data class Connection(
        val transport: FramedNetTransport,
        val session: NetSession,
    )

    private val acknowledgementLog = mutableListOf<Long>()
    private val snapshotLog = ArrayDeque<Snapshot>()
    private val reconnectLock = Any()

    @Volatile
    private var reconnectThread: Thread? = null

    @Volatile
    private var pendingConnection: Result<Connection>? = null

    @Volatile
    private var reconnectPending: Boolean = false

    @Volatile
    private var lastInboundMillis: Long = clockMillis()

    private var lastPingMillis: Long = lastInboundMillis

    /** Last error observed by [poll] or [sendInput]. Cleared after a successful reconnect. */
    @Volatile
    var lastError: Throwable? = null
        private set

    /** Last error that abandoned a connection, retained across a successful reconnect. */
    @Volatile
    var lastDisconnectError: Throwable? = null
        private set

    /** True once `serverWelcome` was processed. */
    var connected: Boolean = false
        private set

    /** True once `clientReady` was sent. */
    var ready: Boolean = false
        private set

    /** True after [close] or after a bounded [ReconnectPolicy] exhausted its attempts. */
    @Volatile
    var closed: Boolean = false
        private set

    /** Successful automatic reconnects since this client was created. */
    @Volatile
    var reconnectCount: Int = 0
        private set

    /** Increments every time a new transport/session pair replaces the previous one. */
    @Volatile
    var connectionEpoch: Int = 0
        private set

    /** Attempts made by the current reconnect worker; reset after a successful reconnect. */
    @Volatile
    var reconnectAttempts: Int = 0
        private set

    /** True while a transport failure is being retried. */
    val reconnecting: Boolean get() = !closed && reconnectPending

    var latestSnapshot: Snapshot? = null
        private set

    /** Last explicitly requested pocket-events request still awaiting a page (one in-flight max). */
    var pendingPocketEventsRequestId: Long? = null
        private set
    var pendingPocketEventsScope: PocketEventsScope? = null
        private set
    var pendingPocketEventsCursor: Long? = null
        private set
    private var pendingPocketEventsEpoch: Int = 0
    private var pendingPocketEventsLimit: Int = 0
    private var lastPocketEventsRequestId: Long = 0L

    /** Latest application command result matched to the pending request, if any. */
    var latestApplicationCommandResult: org.oncraft.net.ApplicationCommandResult? = null
        private set
    var pendingApplicationCommandRequestId: Long? = null
        private set
    var pendingApplicationCommandId: String? = null
        private set
    private var pendingApplicationCommandEpoch: Int = 0
    private var lastApplicationCommandRequestId: Long = 0L

    /** Last accepted bounded page for the current connection epoch/request. */
    var latestPocketEventsPage: PocketEventsPage? = null
        private set

    val sessionId: String get() = session.sessionId

    val state: NetSessionState get() = session.state

    /** Session tick, synchronised from the highest received snapshot. */
    val tick: Long get() = session.tick

    val acknowledgements: List<Long> get() = acknowledgementLog.toList()

    val snapshots: List<Snapshot> get() = snapshotLog.toList()

    /**
     * Polls all queued envelopes. Returns the number of events processed.
     * Never blocks; call it from the owner thread. When a reconnect worker has produced a new
     * session, this installs it and drives the handshake on the following iterations.
     */
    fun poll(): Int {
        if (closed) return 0
        installPendingConnection()
        if (closed) return 0
        if (reconnectPending) {
            startReconnectIfNeeded()
            return 0
        }

        superviseHeartbeat()
        if (closed) return 0
        if (reconnectPending) {
            startReconnectIfNeeded()
            return 0
        }

        var processed = 0
        while (!closed && !reconnectPending) {
            when (val received = session.receive()) {
                is Result.Failure -> {
                    if (isConnectionFailure(received.error)) {
                        handleConnectionLost(received.error)
                    } else {
                        lastError = received.error
                    }
                    break
                }
                is Result.Success -> {
                    val event = received.value ?: break
                    processed += 1
                    lastInboundMillis = clockMillis()
                    if (!handleEvent(event)) break
                }
            }
        }

        if (!closed && !reconnectPending) sendHeartbeatIfDue()
        if (!closed) startReconnectIfNeeded()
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
        val sent = session.sendInput(commands, session.tick)
        if (sent is Result.Failure && isConnectionFailure(sent.error)) {
            handleConnectionLost(sent.error)
        }
        return sent
    }

    /** Explicit opt-in read request. One in-flight per connection; caller owns cursor persistence. */
    fun requestPocketEvents(
        requestId: Long,
        cursor: Long,
        limit: Int,
        scope: PocketEventsScope,
    ): Result<NetEnvelope> {
        if (closed) return failure(NetErrorCode.DISCONNECTED, "Client is closed")
        if (!ready || !connected) return failure(NetErrorCode.HANDSHAKE_REQUIRED, "Client handshake is not complete")
        if (pendingPocketEventsRequestId != null) {
            return failure(NetErrorCode.INVALID_FIELD, "Pocket events request already in flight")
        }
        if (requestId !in 1L until Long.MAX_VALUE || requestId <= lastPocketEventsRequestId) return failure(NetErrorCode.INVALID_FIELD, "requestId must strictly increase in this connection")
        if (cursor !in 1L until Long.MAX_VALUE) return failure(NetErrorCode.INVALID_FIELD, "cursor must be >= 1")
        if (limit !in 1..32) return failure(NetErrorCode.INVALID_FIELD, "limit must be in 1..32")
        val sent = session.send(PocketEventsRequest(requestId, cursor, limit, scope))
        if (sent is Result.Failure) {
            if (isConnectionFailure(sent.error)) handleConnectionLost(sent.error)
            return sent
        }
        lastPocketEventsRequestId = requestId
        pendingPocketEventsRequestId = requestId
        pendingPocketEventsScope = scope
        pendingPocketEventsCursor = cursor
        pendingPocketEventsEpoch = connectionEpoch
        pendingPocketEventsLimit = limit
        latestPocketEventsPage = null
        return sent
    }

    /**
     * Explicit opt-in application command request. One in-flight per connection epoch.
     * No default requests. Caller owns commandId idempotency at app level.
     */
    fun sendApplicationCommand(
        requestId: Long,
        commandId: String,
        commandType: String,
        pocketId: String,
        pocketGeneration: Long,
        payload: String,
    ): Result<NetEnvelope> {
        if (closed) return failure(NetErrorCode.DISCONNECTED, "Client is closed")
        if (!ready || !connected) return failure(NetErrorCode.HANDSHAKE_REQUIRED, "Client handshake is not complete")
        if (pendingApplicationCommandRequestId != null) {
            return failure(NetErrorCode.INVALID_FIELD, "Application command request already in flight")
        }
        if (requestId !in 1L until Long.MAX_VALUE || requestId <= lastApplicationCommandRequestId) {
            return failure(NetErrorCode.INVALID_FIELD, "requestId must strictly increase in this connection")
        }
        val request = org.oncraft.net.ApplicationCommandRequest(requestId, commandId, commandType, pocketId, pocketGeneration, payload)
        val sent = session.send(request)
        if (sent is Result.Failure) {
            if (isConnectionFailure(sent.error)) handleConnectionLost(sent.error)
            return sent
        }
        lastApplicationCommandRequestId = requestId
        pendingApplicationCommandRequestId = requestId
        pendingApplicationCommandId = commandId
        pendingApplicationCommandEpoch = connectionEpoch
        latestApplicationCommandResult = null
        return sent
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
     * advances independently. A client with an active reconnect policy keeps polling while the
     * helper waits, so it can become ready on a new session.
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
        reconnectPending = false
        pendingPocketEventsRequestId = null
        pendingPocketEventsScope = null
        pendingPocketEventsCursor = null
        latestPocketEventsPage = null
        pendingApplicationCommandRequestId = null
        pendingApplicationCommandId = null
        latestApplicationCommandResult = null
        val pending = synchronized(reconnectLock) {
            reconnectThread?.interrupt()
            val value = pendingConnection
            pendingConnection = null
            value
        }
        if (pending is Result.Success) pending.value.session.close()
        session.close()
    }

    /**
     * Drops the current connection as if the socket failed. Test seam for reconnect coverage;
     * production failures arrive through [poll] or [sendInput].
     */
    internal fun simulateTransportFailure() {
        handleConnectionLost(
            NetProtocolException(NetErrorCode.TRANSPORT_IO, "Simulated transport failure"),
        )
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

    private fun superviseHeartbeat() {
        val options = heartbeat ?: return
        if (!ready) return
        val now = clockMillis()
        val idle = now - lastInboundMillis
        if (idle > options.timeoutMillis) {
            handleConnectionLost(
                NetProtocolException(
                    NetErrorCode.HEARTBEAT_TIMEOUT,
                    "No frame from the host for $idle ms (timeout ${options.timeoutMillis} ms)",
                ),
            )
        }
    }

    private fun sendHeartbeatIfDue() {
        val options = heartbeat ?: return
        if (!ready) return
        val now = clockMillis()
        if (now - lastPingMillis < options.intervalMillis) return
        lastPingMillis = now
        when (val ping = session.sendPing(now)) {
            is Result.Failure -> if (isConnectionFailure(ping.error)) {
                handleConnectionLost(ping.error)
            }
            is Result.Success -> Unit
        }
    }

    private fun handleEvent(event: NetEvent): Boolean {
        when (event) {
            is NetEvent.Connected -> {
                connected = true
                when (val sent = session.sendReady()) {
                    is Result.Failure -> {
                        if (isConnectionFailure(sent.error)) {
                            handleConnectionLost(sent.error)
                            return false
                        }
                        lastError = sent.error
                    }
                    is Result.Success -> {
                        ready = true
                        val now = clockMillis()
                        lastInboundMillis = now
                        lastPingMillis = now
                    }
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
            is NetEvent.PingReceived,
            is NetEvent.PongReceived,
            -> Unit
            is NetEvent.PocketEventsPageReceived -> {
                val page = event.page
                val pendingId = pendingPocketEventsRequestId
                val pendingScope = pendingPocketEventsScope
                val pendingCursor = pendingPocketEventsCursor
                val pendingEpoch = pendingPocketEventsEpoch
                val valid = pendingId != null &&
                    pendingScope != null &&
                    pendingCursor != null &&
                    pendingEpoch == connectionEpoch &&
                    page.requestId == pendingId &&
                    page.scope == pendingScope &&
                    page.cursor == pendingCursor &&
                    page.events.size <= pendingPocketEventsLimit &&
                    (page.events.size < pendingPocketEventsLimit || page.nextSequence == page.events.last().sequence + 1L) &&
                    (!page.denied || spectator)
                if (!valid) {
                    // Reject bogus/stale/mismatched page. Clear pending so caller can recover explicitly.
                    pendingPocketEventsRequestId = null
                    pendingPocketEventsScope = null
                    pendingPocketEventsCursor = null
                    latestPocketEventsPage = null
                    val error = NetProtocolException(NetErrorCode.UNEXPECTED_MESSAGE, "Pocket events page did not match pending request")
                    lastError = error
                    handleConnectionLost(error)
                    return false
                } else {
                    latestPocketEventsPage = page
                    pendingPocketEventsRequestId = null
                    pendingPocketEventsScope = null
                    pendingPocketEventsCursor = null
                }
            }
            is NetEvent.ApplicationCommandResultReceived -> {
                val result = event.result
                val pendingId = pendingApplicationCommandRequestId
                val pendingCmdId = pendingApplicationCommandId
                val valid = pendingId != null &&
                    pendingCmdId != null &&
                    pendingApplicationCommandEpoch == connectionEpoch &&
                    result.requestId == pendingId &&
                    result.commandId == pendingCmdId
                if (!valid) {
                    pendingApplicationCommandRequestId = null
                    pendingApplicationCommandId = null
                    latestApplicationCommandResult = null
                    val error = NetProtocolException(NetErrorCode.UNEXPECTED_MESSAGE, "Application command result did not match pending request")
                    lastError = error
                    handleConnectionLost(error)
                    return false
                }
                latestApplicationCommandResult = result
                pendingApplicationCommandRequestId = null
                pendingApplicationCommandId = null
            }
            is NetEvent.Disconnected -> {
                handleConnectionLost(
                    NetProtocolException(
                        NetErrorCode.DISCONNECTED,
                        "Host disconnected: ${event.reason}",
                    ),
                )
                return false
            }
            is NetEvent.Ready,
            is NetEvent.InputReceived,
            is NetEvent.PocketEventsRequested,
            is NetEvent.ApplicationCommandRequested,
            -> {
                lastError = NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Client received a server-only event",
                )
            }
        }
        return true
    }

    private fun handleConnectionLost(error: Throwable) {
        if (closed) return
        lastError = error
        lastDisconnectError = error
        connected = false
        ready = false
        pendingPocketEventsRequestId = null
        pendingPocketEventsScope = null
        pendingPocketEventsCursor = null
        latestPocketEventsPage = null
        pendingApplicationCommandRequestId = null
        pendingApplicationCommandId = null
        latestApplicationCommandResult = null
        session.close()
        val policy = reconnectPolicy
        if (policy == null) {
            closed = true
            reconnectPending = false
            return
        }
        reconnectPending = true
        startReconnectIfNeeded()
    }

    private fun startReconnectIfNeeded() {
        val policy = reconnectPolicy ?: return
        if (closed || !reconnectPending) return
        synchronized(reconnectLock) {
            if (closed || !reconnectPending) return
            if (pendingConnection != null || reconnectThread?.isAlive == true) return
            reconnectAttempts = 0
            val worker = Thread({ reconnectLoop(policy) }, RECONNECT_THREAD_NAME)
            worker.isDaemon = true
            reconnectThread = worker
            worker.start()
        }
    }

    private fun reconnectLoop(policy: ReconnectPolicy) {
        var attempt = 0
        var delay = policy.initialDelayMillis
        while (!closed) {
            if (delay > 0L) {
                try {
                    Thread.sleep(delay)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
            if (closed) return
            attempt += 1
            reconnectAttempts = attempt
            when (val opened = openConnection(spec, policy.connectTimeoutMillis)) {
                is Result.Success -> {
                    synchronized(reconnectLock) {
                        if (closed) {
                            opened.value.session.close()
                        } else {
                            pendingConnection = opened
                        }
                    }
                    return
                }
                is Result.Failure -> {
                    lastError = opened.error
                    if (policy.maxAttempts > 0 && attempt >= policy.maxAttempts) {
                        synchronized(reconnectLock) {
                            if (!closed) pendingConnection = opened
                        }
                        return
                    }
                    delay = policy.nextDelay(delay)
                }
            }
        }
    }

    private fun installPendingConnection() {
        val pending = synchronized(reconnectLock) {
            val next = pendingConnection ?: return
            pendingConnection = null
            reconnectThread = null
            next
        }
        when (pending) {
            is Result.Success -> {
                session.close()
                transport = pending.value.transport
                session = pending.value.session
                connected = false
                ready = false
                reconnectPending = false
                reconnectAttempts = 0
                reconnectCount += 1
                connectionEpoch += 1
                lastError = null
                val now = clockMillis()
                lastInboundMillis = now
                lastPingMillis = now
                // Sequences and ticks restart on the new session. Keep latestSnapshot for
                // rendering continuity, but never replay old log entries into a fresh caller.
                snapshotLog.clear()
                acknowledgementLog.clear()
                pendingPocketEventsRequestId = null
                pendingPocketEventsScope = null
                pendingPocketEventsCursor = null
                pendingPocketEventsEpoch = connectionEpoch
                lastPocketEventsRequestId = 0L
                latestPocketEventsPage = null
                pendingApplicationCommandRequestId = null
                pendingApplicationCommandId = null
                pendingApplicationCommandEpoch = connectionEpoch
                lastApplicationCommandRequestId = 0L
                latestApplicationCommandResult = null
            }
            is Result.Failure -> {
                lastError = pending.error
                closed = true
                reconnectPending = false
                session.close()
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

    private fun isConnectionFailure(error: Throwable): Boolean {
        val code = (error as? NetProtocolException)?.code ?: return false
        return code == NetErrorCode.TRANSPORT_CLOSED ||
            code == NetErrorCode.TRANSPORT_IO ||
            code == NetErrorCode.FRAME_TOO_LARGE ||
            code == NetErrorCode.FRAME_TRUNCATED ||
            code == NetErrorCode.DISCONNECTED ||
            code == NetErrorCode.HEARTBEAT_TIMEOUT
    }

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    private data class ConnectionSpec(
        val playerId: String,
        val host: String,
        val port: Int,
        val protocolVersion: Int,
        val playerName: String,
        val maxFrameBytes: Int,
        val transportFactory: NetClientTransportFactory,
        val sharedSecret: String?,
        val capabilityToken: String? = null,
        val spectator: Boolean = false,
    )

    companion object {
        private const val MAX_SNAPSHOT_HISTORY = 600
        private const val FLUSH_TIMEOUT_MILLIS = 500L
        private const val RECONNECT_THREAD_NAME = "oncraft-net-client-reconnect"

        /**
         * Connects to `host:port`, sends `clientHello` and returns the un-ready client.
         *
         * [transportFactory] defaults to plaintext loopback TCP. Pass `TlsClientTransportFactory`
         * from `:net-tls` for an encrypted connection. [sharedSecret] is sent as the additive
         * `clientHello.authToken` field; `null` sends no token. [capabilityToken] is sent as the
         * separate additive `clientHello.capabilityToken` claim; the host alone decides what it
         * grants, and an unknown token is refused.
         *
         * [reconnect] `null` preserves the historical behaviour: a transport failure closes the
         * client. A [ReconnectPolicy] enables background retries under the same [playerId].
         * [heartbeat] `null` disables liveness probes; [HeartbeatOptions] sends pings and treats a
         * silent host as a failed connection.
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
            capabilityToken: String? = null,
            spectator: Boolean = false,
            reconnect: ReconnectPolicy? = null,
            heartbeat: HeartbeatOptions? = null,
            clockMillis: () -> Long = System::currentTimeMillis,
        ): Result<NetworkClient> {
            if (playerId.isBlank()) {
                return Result.Failure(
                    NetProtocolException(NetErrorCode.INVALID_FIELD, "playerId must not be blank"),
                )
            }
            if (connectTimeoutMillis <= 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "connectTimeoutMillis must be > 0, got $connectTimeoutMillis",
                    ),
                )
            }
            if (maxFrameBytes <= 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "maxFrameBytes must be > 0, got $maxFrameBytes",
                    ),
                )
            }
            if (sharedSecret != null) {
                when (val token = NetAuth.validateRequiredToken(sharedSecret)) {
                    is Result.Failure -> return token
                    is Result.Success -> Unit
                }
            }
            if (capabilityToken != null) {
                when (val token = NetAuth.validateRequiredToken(capabilityToken)) {
                    is Result.Failure -> return token
                    is Result.Success -> Unit
                }
            }
            val spec = ConnectionSpec(
                playerId = playerId,
                host = host,
                port = port,
                protocolVersion = protocolVersion,
                playerName = playerName,
                maxFrameBytes = maxFrameBytes,
                transportFactory = transportFactory,
                sharedSecret = sharedSecret,
                capabilityToken = capabilityToken,
                spectator = spectator,
            )
            val opened = openConnection(spec, connectTimeoutMillis)
            return when (opened) {
                is Result.Failure -> opened
                is Result.Success -> Result.Success(
                    NetworkClient(
                        playerId = playerId,
                        spec = spec,
                        reconnectPolicy = reconnect,
                        heartbeat = heartbeat,
                        clockMillis = clockMillis,
                        transport = opened.value.transport,
                        session = opened.value.session,
                    ),
                )
            }
        }

        private fun openConnection(
            spec: ConnectionSpec,
            connectTimeoutMillis: Int,
        ): Result<Connection> {
            val transport = when (
                val opened = spec.transportFactory.connect(
                    host = spec.host,
                    port = spec.port,
                    connectTimeoutMillis = connectTimeoutMillis,
                    maxFrameBytes = spec.maxFrameBytes,
                )
            ) {
                is Result.Failure -> return opened
                is Result.Success -> opened.value
            }
            val session = NetSession(
                transport = transport,
                role = NetRole.CLIENT,
                playerId = spec.playerId,
                protocolVersion = spec.protocolVersion,
                playerName = spec.playerName,
                baseSeed = 0L,
                sessionIdPrefix = "client",
                authToken = spec.sharedSecret,
                capabilityToken = spec.capabilityToken,
                spectatorClaim = spec.spectator,
            )
            val hello = session.connect(spec.protocolVersion)
            if (hello is Result.Failure) {
                transport.close()
                return hello
            }
            return Result.Success(Connection(transport, session))
        }
    }
}
