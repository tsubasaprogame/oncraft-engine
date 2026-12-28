package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.Ack
import org.oncraft.net.InputFrame
import org.oncraft.net.NetAuth
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetEvent
import org.oncraft.net.NetProtocol
import org.oncraft.net.NetProtocolException
import org.oncraft.net.NetRole
import org.oncraft.net.NetSession
import org.oncraft.net.NetSessionState
import org.oncraft.net.Snapshot
import org.oncraft.uicontrol.AuditEntry
import org.oncraft.uicontrol.Effect
import org.oncraft.uicontrol.EffectDecision
import org.oncraft.uicontrol.Principal
import java.net.InetAddress
import java.util.ArrayDeque
import java.util.TreeMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** A protocol error observed by the host. Duplicate/out-of-order inputs are recoverable. */
data class HostRejection(
    val code: NetErrorCode,
    val playerId: String?,
    val sessionId: String?,
    val message: String,
)

/** Result of one host tick. */
data class HostTick(
    val tick: Long,
    val checksum: String,
    val stateChecksum: String,
    val players: List<PlayerSnapshot>,
    val acceptedInputs: Int,
    val snapshot: WorldSnapshot,
)

/**
 * Host-authoritative network mode over framed TCP.
 *
 * Lifecycle:
 * 1. [bind] creates a [TcpServer] on `bindAddress` (loopback by default, port `0` means
 *    ephemeral) and starts one daemon accept thread. Accepted sockets are placed on a
 *    thread-safe queue.
 * 2. [poll] drains accepted sockets, creates one server [NetSession] per connection (with a unique
 *    deterministic session-id prefix), and processes all queued envelopes. Handshake, sequence
 *    checks and session-id checks belong to `:net-protocol`.
 * 3. [tick] applies accepted input frames to the [NetworkWorld] in stable `playerId` order,
 *    advances the world by one fixed step, acknowledges accepted sequences and broadcasts a
 *    [Snapshot] to every connected client.
 *
 * The simulation is strictly single-threaded: only the caller of [poll], [tick], [worldSnapshot]
 * and [close] touches world or session state. Socket I/O runs on daemon threads owned by
 * [TcpNetTransport]. Ticks are caller-driven at a fixed rate; the host never sleeps or reads a
 * clock.
 */
class NetworkHost private constructor(
    private val hostId: String,
    private val server: FramedServer,
    private val world: NetworkWorld,
    private val protocolVersion: Int,
    private val seed: Long,
    private val authToken: String?,
    private val reconnectGraceTicks: Int,
    private val heartbeatTimeoutTicks: Int,
    private val rateLimiterFactory: InboundRateLimiterFactory,
    private val director: DirectorControl? = null,
) : AutoCloseable {
    private class ClientConnection(
        val session: NetSession,
        val rateLimiter: InboundRateLimiter,
        var lastInboundTick: Long,
    ) {
        var sessionId: String = ""
        var playerId: String? = null
        var ready: Boolean = false
        var closed: Boolean = false

        /** Principal resolved from the hello's capability token, if any. */
        var principal: Principal? = null
    }

    private class PendingEffect(
        val connection: ClientConnection,
        val principal: Principal,
        val commands: List<NetCommand>,
        val sequence: Long,
    )

    private data class PendingInput(
        val connection: ClientConnection,
        val playerId: String,
        val frame: InputFrame,
    )

    private val connections = mutableListOf<ClientConnection>()
    private val acceptedTransports = ConcurrentLinkedQueue<FramedNetTransport>()
    private val pendingInputs = mutableListOf<PendingInput>()
    private val pendingEffects = mutableListOf<PendingEffect>()
    private val disconnectedSince = TreeMap<String, Long>()
    private val rejectionLog = ArrayDeque<HostRejection>()
    private val locations = PlayerLocationRegistry()
    private val accepting = AtomicBoolean(true)
    private val acceptThread: Thread
    private var connectionCounter: Long = 0L
    private var closed: Boolean = false

    /** Actual bound port, useful when [bind] was called with `0`. */
    val port: Int get() = server.port

    /** Last unexpected listener failure, if any. */
    var lastAcceptError: NetProtocolException? = null
        private set

    /** Protocol errors in arrival order. The log is capped at [MAX_REJECTIONS]. */
    val rejections: List<HostRejection> get() = rejectionLog.toList()

    /** Ready player ids, sorted and de-duplicated. */
    val readyPlayerIds: List<String>
        get() = connections
            .asSequence()
            .filter { it.ready && !it.closed }
            .mapNotNull { it.playerId }
            .distinct()
            .sorted()
            .toList()

    /** Connections that completed the handshake and are not closed. */
    val connectedClientCount: Int
        get() = connections.count { !it.closed && it.session.state == NetSessionState.CONNECTED }

    /** Accepted input frames waiting for the next [tick]. */
    val pendingInputCount: Int get() = pendingInputs.size

    /** Accepted effect commands waiting for the next [tick]. */
    val pendingEffectCount: Int get() = pendingEffects.size

    /** Append-only director audit, including refusals. Empty when no control is configured. */
    fun directorAudit(): List<AuditEntry> = director?.audit() ?: emptyList()

    /** Effects that reached the director sink, in application order. */
    fun appliedDirectorEffects(): List<Effect> =
        director?.appliedEffects()?.map(AppliedEffect::effect) ?: emptyList()

    /** Players currently present in the authoritative world, connected or in grace. */
    val playerCount: Int get() = world.playerCount

    /** Authoritative pocket location for a player (default when unknown). */
    fun playerLocation(playerId: String): PlayerLocation = locations.locationOf(playerId)

    /** Registers a known pocket ID. Owner-side; required before moving players into it. */
    fun registerPocket(pocketId: String): Result<String> = locations.registerPocket(pocketId)

    /** Unregisters a pocket ID. Fails when unknown, default, or occupied. */
    fun unregisterPocket(pocketId: String): Result<String> = locations.unregisterPocket(pocketId)

    /** Known pocket IDs in registration order (default first). */
    fun knownPocketIds(): List<String> = locations.knownPocketIds()

    /** Owner-side transition to another pocket. Rejects unknown/inactive players and invalid/unknown pockets. */
    fun movePlayerToPocket(playerId: String, pocketId: String): Result<PlayerLocation> {
        if (!readyPlayerIds.contains(playerId)) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.INVALID_FIELD, "Player '$playerId' is not active"),
            )
        }
        return locations.movePlayer(playerId, pocketId)
    }

    /** World capacity passed to [bind]. */
    val maxPlayers: Int get() = world.maxPlayers

    /** Ready players whose connection closed and whose grace window has not expired yet. */
    val disconnectedPlayerIds: List<String> get() = disconnectedSince.keys.toList()

    init {
        require(hostId.isNotBlank()) { "hostId must not be blank" }
        acceptThread = Thread(::acceptLoop, "oncraft-net-host-accept").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Processes all queued envelopes. Returns the number of accepted events and recoverable
     * rejections handled. Safe to call without ticking, e.g. to complete a handshake.
     */
    fun poll(): Int {
        if (closed) return 0
        drainAcceptedTransports()
        var processed = 0
        val iterator = connections.iterator()
        while (iterator.hasNext()) {
            val connection = iterator.next()
            if (connection.closed) {
                iterator.remove()
                continue
            }
            processed += drainConnection(connection)
            if (connection.closed || connection.session.state == NetSessionState.CLOSED ||
                connection.session.state == NetSessionState.DISCONNECTED
            ) {
                noteDisconnected(connection)
                iterator.remove()
            }
        }
        return processed
    }

    /** Current world snapshot without advancing the simulation. */
    fun worldSnapshot(): WorldSnapshot = world.snapshot()

    private fun visibleSnapshotFor(connection: ClientConnection): WorldSnapshot? {
        val pocketId = when {
            connection.session.peerSpectator -> PlayerLocationRegistry.DEFAULT_POCKET_ID
            connection.playerId != null -> locations.pocketOf(connection.playerId!!)
            else -> return null
        }
        val visiblePlayers = world.playerIds().filter { locations.pocketOf(it) == pocketId }
        return world.snapshotFor(visiblePlayers)
    }

    /**
     * Applies all pending inputs, advances exactly one fixed step and broadcasts the snapshot.
     * Input frames are applied in ascending `playerId` then sequence order, independent of socket
     * arrival order, so identical scripts produce identical world state.
     */
    fun tick(): Result<HostTick> {
        if (closed) {
            return failure(NetErrorCode.DISCONNECTED, "Host is closed")
        }
        poll()
        expireIdleConnections()
        expireDisconnectedPlayers()

        applyPendingEffects()

        val accepted = pendingInputs.toList()
        pendingInputs.clear()
        var acceptedInputs = 0
        accepted
            .sortedWith(compareBy({ it.playerId }, { it.frame.sequence }))
            .forEach { pending ->
                if (pending.connection.closed) return@forEach
                when (val applied = world.applyCommands(pending.playerId, pending.frame.commands)) {
                    is Result.Failure -> record(
                        connection = pending.connection,
                        error = applied.error,
                        playerId = pending.playerId,
                    )
                    is Result.Success -> {
                        acceptedInputs += 1
                        when (val acked = pending.connection.session.send(Ack(pending.frame.sequence))) {
                            is Result.Failure -> {
                                record(pending.connection, acked.error, pending.playerId)
                                closeConnection(pending.connection)
                            }
                            is Result.Success -> Unit
                        }
                    }
                }
            }

        when (val stepped = world.step()) {
            is Result.Failure -> return Result.Failure(stepped.error)
            is Result.Success -> Unit
        }

        val snapshot = world.snapshot()
        val recipients = connections
            .filter { !it.closed && it.session.state == NetSessionState.CONNECTED }
            .sortedWith(compareBy({ it.playerId ?: "" }, { it.sessionId }))
        for (connection in recipients) {
            syncSessionTick(connection, snapshot.tick)
            if (connection.closed) continue
            val visible = visibleSnapshotFor(connection) ?: continue
            val payload = Snapshot(
                tick = visible.tick,
                checksum = visible.stateChecksum,
                state = visible.state,
            )
            when (val sent = connection.session.send(payload)) {
                is Result.Failure -> {
                    record(connection, sent.error, connection.playerId)
                    closeConnection(connection)
                }
                is Result.Success -> Unit
            }
        }

        return Result.Success(
            HostTick(
                tick = snapshot.tick,
                checksum = snapshot.checksum,
                stateChecksum = snapshot.stateChecksum,
                players = snapshot.players,
                acceptedInputs = acceptedInputs,
                snapshot = snapshot,
            ),
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        accepting.set(false)
        server.close()
        while (true) {
            val transport = acceptedTransports.poll() ?: break
            transport.close()
        }
        connections.forEach {
            it.closed = true
            it.session.close()
        }
        connections.clear()
        pendingInputs.clear()
        if (Thread.currentThread() !== acceptThread) acceptThread.join(ACCEPT_JOIN_MILLIS)
    }

    private fun acceptLoop() {
        while (accepting.get()) {
            when (val accepted = server.accept()) {
                is Result.Success -> acceptedTransports.add(accepted.value)
                is Result.Failure -> {
                    if (accepting.get()) {
                        lastAcceptError = accepted.error as? NetProtocolException
                            ?: NetProtocolException(
                                NetErrorCode.TRANSPORT_IO,
                                "TCP accept failed: ${accepted.error.message}",
                                accepted.error,
                            )
                    }
                    return
                }
            }
        }
    }

    private fun drainAcceptedTransports() {
        while (true) {
            val transport = acceptedTransports.poll() ?: break
            if (closed) {
                transport.close()
                continue
            }
            if (connectionCounter == Long.MAX_VALUE) {
                transport.close()
                continue
            }
            connectionCounter += 1
            val session = NetSession(
                transport = transport,
                role = NetRole.SERVER,
                playerId = hostId,
                protocolVersion = protocolVersion,
                playerName = hostId,
                baseSeed = seed,
                sessionIdPrefix = "session-$connectionCounter",
                authToken = authToken,
            )
            when (val listening = session.connect()) {
                is Result.Failure -> {
                    transport.close()
                    record(null, listening.error, null)
                }
                is Result.Success -> {
                    connections += ClientConnection(
                        session = session,
                        rateLimiter = rateLimiterFactory.create(),
                        lastInboundTick = world.tick,
                    )
                }
            }
        }
    }

    private fun drainConnection(connection: ClientConnection): Int {
        var processed = 0
        while (!closed && !connection.closed) {
            when (val received = connection.session.receive()) {
                is Result.Failure -> {
                    val code = codeOf(received.error)
                    if (code == NetErrorCode.DUPLICATE_SEQUENCE ||
                        code == NetErrorCode.OUT_OF_ORDER_SEQUENCE
                    ) {
                        // A reachable peer sent a frame, even if the sequence was rejected.
                        connection.lastInboundTick = world.tick
                        record(connection, received.error, connection.playerId)
                        processed += 1
                        continue
                    }
                    record(connection, received.error, connection.playerId)
                    closeConnection(connection)
                    break
                }
                is Result.Success -> {
                    val event = received.value ?: break
                    if (!connection.rateLimiter.tryAcquire()) {
                        record(
                            connection,
                            NetProtocolException(
                                NetErrorCode.RATE_LIMITED,
                                "Inbound frame rate limit exceeded; closing connection",
                            ),
                            connection.playerId,
                        )
                        closeConnection(connection)
                        break
                    }
                    processed += 1
                    connection.lastInboundTick = world.tick
                    if (!handleEvent(connection, event)) break
                }
            }
        }
        return processed
    }

    private fun handleEvent(connection: ClientConnection, event: NetEvent): Boolean = when (event) {
        is NetEvent.Connected -> {
            connection.sessionId = event.sessionId
            bindPrincipal(connection)
        }
        is NetEvent.Ready -> handleReady(connection, event.playerId)
        is NetEvent.InputReceived -> handleInput(connection, event.playerId, event.frame)
        is NetEvent.SnapshotReceived -> {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A client must not send snapshots",
                ),
                connection.playerId,
            )
            closeConnection(connection)
            false
        }
        is NetEvent.Acknowledged -> {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A client must not send acknowledgements",
                ),
                connection.playerId,
            )
            closeConnection(connection)
            false
        }
        is NetEvent.Disconnected -> {
            closeConnection(connection)
            false
        }
        is NetEvent.PingReceived,
        is NetEvent.PongReceived,
        -> true
    }

    private fun handleReady(connection: ClientConnection, playerId: String): Boolean {
        if (connection.ready) {
            if (connection.playerId == playerId) return true
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "ClientReady for '$playerId' after binding to '${connection.playerId}'",
                ),
                playerId,
            )
            closeConnection(connection)
            return false
        }
        if (connection.session.peerSpectator) {
            // An observer never becomes a world player. It still binds the session id and
            // receives every snapshot, but no player is created or replaced.
            connection.playerId = playerId
            connection.ready = true
            return true
        }
        val added = world.addPlayer(playerId)
        if (added is Result.Failure) {
            record(connection, added.error, playerId)
            closeConnection(connection)
            return false
        }
        val existing = connections.firstOrNull {
            it !== connection && it.ready && !it.closed && it.playerId == playerId
        }
        if (existing != null) {
            record(
                existing,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Player '$playerId' reconnected; replacing the previous connection",
                ),
                playerId,
            )
            closeConnection(existing)
        }
        connection.playerId = playerId
        connection.ready = true
        disconnectedSince.remove(playerId)
        locations.ensureAssigned(playerId)
        return true
    }

    private fun handleInput(
        connection: ClientConnection,
        playerId: String,
        frame: InputFrame,
    ): Boolean {
        if (connection.session.peerSpectator) {
            // Observations are read-only in every plane: world commands and director effects
            // are both refused, and the connection stays open so the observer keeps its stream.
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.SPECTATOR_READ_ONLY,
                    "Spectator input from '$playerId' was refused; spectators cannot change the world",
                ),
                playerId,
            )
            return true
        }
        if (frame.commands.any(NetCommand::isEffect)) {
            return handleEffectInput(connection, frame)
        }
        if (!connection.ready || connection.playerId != playerId) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Input from '$playerId' before clientReady or outside its session",
                ),
                playerId,
            )
            closeConnection(connection)
            return false
        }
        pendingInputs += PendingInput(connection, playerId, frame)
        return true
    }

    /**
     * Accepts an effect-only frame from a connection holding a resolved principal.
     *
     * Effects are never applied here: the frame is queued and submitted at the next [tick], so an
     * effect cannot interleave with a partially applied world frame. A frame that mixes effect and
     * world commands is rejected as a whole; a connection without a capability principal is
     * refused and nothing changes in the world.
     */
    private fun handleEffectInput(connection: ClientConnection, frame: InputFrame): Boolean {
        if (frame.commands.any { !it.isEffect }) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "A frame must not mix effect and world commands",
                ),
                connection.playerId,
            )
            return true
        }
        if (frame.commands.size > MAX_EFFECTS_PER_FRAME) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.INVALID_FIELD,
                    "Effect frame has ${frame.commands.size} commands, limit is $MAX_EFFECTS_PER_FRAME",
                ),
                connection.playerId,
            )
            return true
        }
        if (director == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.UNEXPECTED_MESSAGE,
                    "Director effects are not enabled on this host",
                ),
                connection.playerId,
            )
            return true
        }
        val principal = connection.principal
        if (principal == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.AUTH_REQUIRED,
                    "Effect command requires a capability token",
                ),
                connection.playerId,
            )
            return true
        }
        pendingEffects += PendingEffect(
            connection = connection,
            principal = principal,
            commands = frame.commands.toList(),
            sequence = frame.sequence,
        )
        return true
    }

    /**
     * Submits queued effect frames at the tick boundary in stable `(principalId, sequence)` order.
     *
     * Only [EffectDecision.Apply] reaches the sink; a duplicate `commandId` replays the recorded
     * result and a refusal stays in the director audit. The frame is acknowledged once, whether
     * or not its effects were permitted — the acknowledgement is transport-level.
     */
    private fun applyPendingEffects() {
        if (pendingEffects.isEmpty()) return
        val frames = pendingEffects.toList()
        pendingEffects.clear()
        val control = director ?: return
        frames
            .sortedWith(compareBy({ it.principal.id }, { it.sequence }))
            .forEach { pending ->
                if (pending.connection.closed) return@forEach
                pending.commands.forEach { command ->
                    control.submit(pending.principal, command, world.tick)
                }
                when (val acked = pending.connection.session.send(Ack(pending.sequence))) {
                    is Result.Failure -> {
                        record(pending.connection, acked.error, pending.connection.playerId)
                        closeConnection(pending.connection)
                    }
                    is Result.Success -> Unit
                }
            }
    }

    /**
     * Resolves the hello's capability claim into a principal. An unknown token closes the
     * connection with [NetErrorCode.AUTH_FAILED]; the token itself never appears in diagnostics.
     */
    private fun bindPrincipal(connection: ClientConnection): Boolean {
        val token = connection.session.peerCapabilityToken ?: return true
        val principal = director?.resolve(token)
        if (principal == null) {
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.AUTH_FAILED,
                    "Capability token was not recognised by this host",
                ),
                null,
            )
            closeConnection(connection)
            return false
        }
        connection.principal = principal
        return true
    }

    private fun syncSessionTick(connection: ClientConnection, worldTick: Long) {
        val delta = worldTick - connection.session.tick
        if (delta <= 0L) return
        when (val advanced = connection.session.tick(delta)) {
            is Result.Failure -> {
                record(connection, advanced.error, connection.playerId)
                closeConnection(connection)
            }
            is Result.Success -> Unit
        }
    }

    private fun closeConnection(connection: ClientConnection) {
        if (connection.closed) return
        connection.closed = true
        noteDisconnected(connection)
        connection.session.close()
    }

    /**
     * Records when a ready player lost its last live connection. Purely tick-based: the grace
     * window is measured in host ticks, so replays and tests never depend on a wall clock.
     */
    private fun noteDisconnected(connection: ClientConnection) {
        val playerId = connection.playerId ?: return
        if (!connection.ready) return
        if (connection.session.peerSpectator) return
        disconnectedSince[playerId] = world.tick
    }

    /**
     * Closes connections that stayed silent for [heartbeatTimeoutTicks] host ticks.
     *
     * A live client sends an application heartbeat (`ping`) even when it has no gameplay input,
     * so half-open TCP connections do not linger as ghost players. The check is tick-based and
     * therefore deterministic: it only runs when the caller advances the host. Closing a ready
     * player starts the normal reconnect grace window.
     */
    private fun expireIdleConnections() {
        if (heartbeatTimeoutTicks <= 0) return
        val now = world.tick
        val idle = connections
            .filter { !it.closed && now - it.lastInboundTick >= heartbeatTimeoutTicks }
            .sortedBy { it.sessionId }
        for (connection in idle) {
            val silentTicks = now - connection.lastInboundTick
            record(
                connection,
                NetProtocolException(
                    NetErrorCode.HEARTBEAT_TIMEOUT,
                    "No inbound frame for $silentTicks ticks " +
                        "(timeout $heartbeatTimeoutTicks ticks)",
                ),
                connection.playerId,
            )
            closeConnection(connection)
        }
    }

    /**
     * Removes players whose grace window elapsed. A player that reconnected in the same poll is
     * cleared in [handleReady] and is not touched here. Ties are resolved by sorted player id so
     * worlds with the same command log expire in the same order.
     */
    private fun expireDisconnectedPlayers() {
        if (reconnectGraceTicks < 0 || disconnectedSince.isEmpty()) return
        val now = world.tick
        val expired = disconnectedSince.entries
            .filter { (now - it.value) >= reconnectGraceTicks }
            .map { it.key }
            .sorted()
        for (playerId in expired) {
            disconnectedSince.remove(playerId)
            if (hasLiveConnection(playerId)) continue
            world.removePlayer(playerId)
            locations.remove(playerId)
        }
    }

    private fun hasLiveConnection(playerId: String): Boolean =
        connections.any { it.ready && !it.closed && it.playerId == playerId }

    private fun record(
        connection: ClientConnection?,
        error: Throwable,
        playerId: String?,
    ) {
        val code = codeOf(error)
        val rejection = HostRejection(
            code = code,
            playerId = playerId ?: connection?.playerId,
            sessionId = connection?.sessionId?.takeIf { it.isNotBlank() },
            message = error.message ?: code.name,
        )
        if (rejectionLog.size >= MAX_REJECTIONS) rejectionLog.removeFirst()
        rejectionLog.addLast(rejection)
    }

    private fun codeOf(error: Throwable): NetErrorCode =
        (error as? NetProtocolException)?.code ?: NetErrorCode.INVALID_FIELD

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    companion object {
        private const val MAX_REJECTIONS = 128
        private const val ACCEPT_JOIN_MILLIS = 500L
        private const val MAX_EFFECTS_PER_FRAME = 8

        /** Default reconnect window: 600 ticks, ten seconds at the demo's 60 Hz cadence. */
        const val DEFAULT_RECONNECT_GRACE_TICKS: Int = 600

        /**
         * Liveness window used by the render demo: 600 ticks, ten seconds at 60 Hz. The library
         * default stays `0` (disabled) so existing hosts keep their behaviour unless they opt in.
         */
        const val DEFAULT_HEARTBEAT_TIMEOUT_TICKS: Int = 600

        /**
         * Binds the host. [port] `0` selects an ephemeral port exposed by [NetworkHost.port].
         * [maxPlayers] is passed to [NetworkWorld] and must be in `1..8`.
         *
         * [serverFactory] defaults to plaintext TCP, preserving the historical behaviour.
         * [bindAddress] defaults to loopback; pass a LAN address (or `0.0.0.0`) to accept remote
         * peers. Pass a TLS factory (for example `TlsServerFactory` from `:net-tls`) for an
         * encrypted listener. [sharedSecret] is the application-layer token every client must
         * present in `clientHello`; `null` keeps the session unauthenticated.
         *
         * [reconnectGraceTicks] keeps a disconnected player's state for that many host ticks so a
         * client can reconnect without losing its position; `0` removes it on the next tick.
         * [heartbeatTimeoutTicks] closes a connection that sent no frame for that many host ticks;
         * `0` disables the check. Enable it together with [NetworkClient] [HeartbeatOptions].
         * [rateLimiterFactory] creates one inbound frame limiter per connection; the default is
         * unlimited and preserves existing throughput.
         */
        fun bind(
            hostId: String = "host",
            port: Int = 0,
            maxPlayers: Int = NetworkWorld.DEFAULT_MAX_PLAYERS,
            protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            seed: Long = 0L,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
            serverFactory: NetServerFactory = PlaintextNetTransportFactory,
            sharedSecret: String? = null,
            bindAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
            reconnectGraceTicks: Int = DEFAULT_RECONNECT_GRACE_TICKS,
            heartbeatTimeoutTicks: Int = 0,
            rateLimiterFactory: InboundRateLimiterFactory = InboundRateLimiterFactory.UNLIMITED,
            director: DirectorControl? = null,
        ): Result<NetworkHost> {
            if (hostId.isBlank()) {
                return Result.Failure(
                    NetProtocolException(NetErrorCode.INVALID_FIELD, "hostId must not be blank"),
                )
            }
            if (maxPlayers !in 1..NetworkWorld.DEFAULT_MAX_PLAYERS) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "maxPlayers must be in 1..${NetworkWorld.DEFAULT_MAX_PLAYERS}, got $maxPlayers",
                    ),
                )
            }
            if (reconnectGraceTicks < 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "reconnectGraceTicks must be >= 0, got $reconnectGraceTicks",
                    ),
                )
            }
            if (heartbeatTimeoutTicks < 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "heartbeatTimeoutTicks must be >= 0, got $heartbeatTimeoutTicks",
                    ),
                )
            }
            if (sharedSecret != null) {
                when (val token = NetAuth.validateRequiredToken(sharedSecret)) {
                    is Result.Failure -> return token
                    is Result.Success -> Unit
                }
            }
            val server = when (val bound = serverFactory.bind(bindAddress, port, maxFrameBytes)) {
                is Result.Failure -> return bound
                is Result.Success -> bound.value
            }
            val world = NetworkWorld(maxPlayers = maxPlayers)
            return Result.Success(
                NetworkHost(
                    hostId = hostId,
                    server = server,
                    world = world,
                    protocolVersion = protocolVersion,
                    seed = seed,
                    authToken = sharedSecret,
                    reconnectGraceTicks = reconnectGraceTicks,
                    heartbeatTimeoutTicks = heartbeatTimeoutTicks,
                    rateLimiterFactory = rateLimiterFactory,
                    director = director,
                ),
            )
        }
    }
}
