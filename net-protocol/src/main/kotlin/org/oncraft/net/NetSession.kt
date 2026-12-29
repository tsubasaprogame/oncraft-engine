package org.oncraft.net

import org.oncraft.core.errors.Result

enum class NetRole {
    CLIENT,
    SERVER,
}

enum class NetSessionState {
    NEW,
    /** Server is waiting for [ClientHello]. */
    LISTENING,
    /** Client sent [ClientHello] and waits for [ServerWelcome]. */
    HELLO_SENT,
    CONNECTED,
    DISCONNECTED,
    CLOSED,
}

/** Accepted inbound message, returned by [NetSession.receive]. */
sealed interface NetEvent {
    data class Connected(
        val sessionId: String,
        val tick: Long,
        val seed: Long? = null,
    ) : NetEvent

    data class Ready(val playerId: String) : NetEvent

    data class InputReceived(val playerId: String, val frame: InputFrame) : NetEvent

    data class SnapshotReceived(val snapshot: Snapshot) : NetEvent

    data class Acknowledged(val sequence: Long) : NetEvent

    data class Disconnected(val reason: String) : NetEvent

    /** A peer liveness probe was accepted; a [Pong] was queued automatically. */
    data class PingReceived(val nonce: Long) : NetEvent

    /** A peer answered a [Ping] with the same [nonce]. */
    data class PongReceived(val nonce: Long) : NetEvent

    /** Client requested an authoritative pocket/campaign event page. */
    data class PocketEventsRequested(val request: PocketEventsRequest) : NetEvent

    /** Server returned an authoritative pocket/campaign event page. */
    data class PocketEventsPageReceived(val page: PocketEventsPage) : NetEvent

    /** Client requested an application command (transport contract only). */
    data class ApplicationCommandRequested(val request: ApplicationCommandRequest) : NetEvent

    /** Server returned an application command result. */
    data class ApplicationCommandResultReceived(val result: ApplicationCommandResult) : NetEvent
}

/**
 * Transport-independent deterministic protocol session.
 *
 * Responsibilities:
 * * handshake: client sends [ClientHello], server assigns a fresh session id and answers with
 *   [ServerWelcome];
 * * outgoing sequence assignment and inbound duplicate/gap detection;
 * * session id, role, message-direction and snapshot checksum validation;
 * * checked, non-negative tick arithmetic.
 *
 * The session never reads a wall clock, starts a thread or uses an RNG. [connect], [send],
 * [receive] and [tick] are all driven synchronously by the caller.
 *
 * A server treats every [ClientHello] as a fresh connection: it allocates a new session id and
 * resets inbound sequence tracking. This doubles as the reconnect path. A client reconnect
 * resets its outgoing sequence in [connect].
 */
class NetSession(
    private val transport: NetTransport,
    val role: NetRole,
    val playerId: String,
    val protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
    private val playerName: String = playerId,
    private val baseSeed: Long = 0L,
    private val sessionIdPrefix: String = "session",
    private val authToken: String? = null,
    private val capabilityToken: String? = null,
    private val spectatorClaim: Boolean = false,
) {
    init {
        require(playerId.isNotBlank()) { "playerId must not be blank" }
        require(sessionIdPrefix.isNotBlank()) { "sessionIdPrefix must not be blank" }
        require(protocolVersion >= 1) { "protocolVersion must be >= 1" }
        if (authToken != null) NetAuth.validateRequiredToken(authToken).getOrThrow()
        if (capabilityToken != null) NetAuth.validateRequiredToken(capabilityToken).getOrThrow()
    }

    /** Empty before the handshake completes. Assigned by [ServerWelcome] afterwards. */
    var sessionId: String = ""
        private set

    var tick: Long = 0L
        private set

    var state: NetSessionState = NetSessionState.NEW
        private set

    /**
     * Capability bearer presented by the peer in `clientHello`, or `null`.
     *
     * Server-side only. The protocol never interprets the value: it is a claim the host resolves
     * against its own token table after the handshake. It is not part of any event, error message
     * or snapshot, and the session clears it on reconnect so a stale claim cannot survive a new
     * handshake.
     */
    var peerCapabilityToken: String? = null
        private set

    /**
     * True when the peer declared itself a spectator in `clientHello`.
     *
     * A spectator claim can only reduce what a connection may do: the host keeps the connection
     * for snapshots and refuses every input frame. Like [peerCapabilityToken] it is cleared on
     * reconnect, so a claim never leaks into a new handshake.
     */
    var peerSpectator: Boolean = false
        private set

    private var nextOutgoingSequence: Long = 0L
    private var lastInboundSequence: Long = -1L
    private var handshakes: Long = 0L
    private var applicationPeerPlayerId: String? = null
    private var applicationLaneReady: Boolean = false

    /**
     * Starts the session.
     *
     * A client resets its counters and queues [ClientHello]. A server starts listening and
     * returns `null`. Reconnecting an already disconnected client is allowed and starts from
     * sequence zero; connecting while a handshake is active is rejected.
     */
    fun connect(protocolVersion: Int = this.protocolVersion): Result<NetEnvelope?> {
        if (protocolVersion < 1) {
            return failure(
                NetErrorCode.INVALID_FIELD,
                "protocolVersion must be >= 1, got $protocolVersion",
            )
        }
        return when (role) {
            NetRole.SERVER -> connectServer()
            NetRole.CLIENT -> connectClient(protocolVersion)
        }
    }

    /**
     * Sends [payload] with the next outgoing sequence and the current tick.
     *
     * An [InputFrame] must already carry the next outgoing sequence and the current tick; use
     * [sendInput] to have the session supply them.
     */
    fun send(payload: NetPayload): Result<NetEnvelope> {
        if (state != NetSessionState.CONNECTED) {
            val code = when (state) {
                NetSessionState.DISCONNECTED, NetSessionState.CLOSED -> NetErrorCode.DISCONNECTED
                else -> NetErrorCode.HANDSHAKE_REQUIRED
            }
            return failure(code, "Cannot send ${payload.type.wireName}: session is $state")
        }
        // New lane is only established after the client ready message. Legacy payload behavior unchanged.
        if ((payload is ApplicationCommandRequest || payload is ApplicationCommandResult) && !applicationLaneReady) return failure(NetErrorCode.HANDSHAKE_REQUIRED, "Application command lane is not ready")
        // Outgoing direction guard for new application-command types only.
        when (payload.type) {
            NetPayloadType.APPLICATION_COMMAND_REQUEST -> if (role != NetRole.CLIENT) return failure(NetErrorCode.UNEXPECTED_MESSAGE, "Only client may send applicationCommandRequest")
            NetPayloadType.APPLICATION_COMMAND_RESULT -> if (role != NetRole.SERVER) return failure(NetErrorCode.UNEXPECTED_MESSAGE, "Only server may send applicationCommandResult")
            else -> Unit
        }
        if (payload is InputFrame) {
            if (payload.sequence != nextOutgoingSequence) {
                return failure(
                    NetErrorCode.INVALID_SEQUENCE,
                    "InputFrame sequence ${payload.sequence} does not match next outgoing " +
                        "sequence $nextOutgoingSequence",
                )
            }
            if (payload.tick != tick) {
                return failure(
                    NetErrorCode.INVALID_TICK,
                    "InputFrame tick ${payload.tick} does not match session tick $tick",
                )
            }
        }

        val sequence = nextOutgoingSequence
        if (sequence == Long.MAX_VALUE) {
            return failure(NetErrorCode.SEQUENCE_OVERFLOW, "Outgoing sequence is exhausted")
        }
        val envelope = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = payload.type,
            sessionId = sessionId,
            playerId = playerId,
            sequence = sequence,
            tick = tick,
            payload = payload,
        )
        val validation = NetJson.validate(envelope)
        if (validation is Result.Failure) return validation

        val sent = transport.send(envelope)
        if (sent is Result.Failure) return sent
        nextOutgoingSequence = sequence + 1
        if (role == NetRole.CLIENT && payload is ClientReady) applicationLaneReady = true
        if (payload is Disconnect) {
            state = NetSessionState.DISCONNECTED
        }
        return Result.Success(envelope)
    }

    /** Convenience for [ClientReady]. */
    fun sendReady(): Result<NetEnvelope> = send(ClientReady)

    /**
     * Sends a liveness probe. The peer answers with [Pong] carrying the same [nonce]; the answer
     * is queued by the peer's [receive], so no application handler is required.
     */
    fun sendPing(nonce: Long = 0L): Result<NetEnvelope> = send(Ping(nonce))

    /** Builds an [InputFrame] with the session's next sequence and current tick. */
    fun sendInput(
        commands: List<NetCommand>,
        frameTick: Long = tick,
    ): Result<NetEnvelope> {
        if (frameTick < 0) {
            return failure(NetErrorCode.INVALID_TICK, "InputFrame tick must be non-negative, got $frameTick")
        }
        return send(
            InputFrame(
                tick = frameTick,
                sequence = nextOutgoingSequence,
                commands = commands,
            ),
        )
    }

    /** Advances the local tick by a checked, non-negative amount. */
    fun tick(by: Long = 1L): Result<Long> {
        if (by < 0) {
            return failure(NetErrorCode.INVALID_TICK, "Tick increment must be non-negative, got $by")
        }
        if (tick > Long.MAX_VALUE - by) {
            return failure(NetErrorCode.TICK_OVERFLOW, "Tick counter overflow: $tick + $by")
        }
        tick += by
        return Result.Success(tick)
    }

    /** Polls the transport and processes at most one envelope. `null` means "nothing queued". */
    fun receive(): Result<NetEvent?> {
        if (state == NetSessionState.CLOSED) {
            return failure(NetErrorCode.DISCONNECTED, "Session is closed")
        }
        return when (val polled = transport.receive()) {
            is Result.Failure -> polled
            is Result.Success -> {
                val envelope = polled.value ?: return Result.Success(null)
                receive(envelope)
            }
        }
    }

    /** Processes one envelope supplied directly, bypassing the transport queue. */
    fun receive(envelope: NetEnvelope): Result<NetEvent> {
        if (state == NetSessionState.CLOSED) {
            return failure(NetErrorCode.DISCONNECTED, "Session is closed")
        }
        val validation = NetJson.validate(envelope)
        if (validation is Result.Failure) return validation

        return when (val payload = envelope.payload) {
            is ClientHello -> receiveClientHello(envelope, payload)
            is ServerWelcome -> receiveServerWelcome(envelope, payload)
            is ClientReady,
            is InputFrame,
            is Snapshot,
            is Ack,
            is Disconnect,
            is Ping,
            is Pong,
            is PocketEventsRequest,
            is PocketEventsPage,
            is ApplicationCommandRequest,
            is ApplicationCommandResult,
            -> receiveEstablished(envelope, payload)
        }
    }

    fun close() {
        if (state != NetSessionState.CLOSED) {
            state = NetSessionState.CLOSED
            transport.close()
        }
    }

    private fun connectServer(): Result<NetEnvelope?> {
        if (state == NetSessionState.CONNECTED || state == NetSessionState.HELLO_SENT) {
            return failure(NetErrorCode.UNEXPECTED_MESSAGE, "Server session is already active")
        }
        if (state == NetSessionState.CLOSED) {
            return failure(NetErrorCode.DISCONNECTED, "Server session is closed")
        }
        resetConnection()
        state = NetSessionState.LISTENING
        return Result.Success(null)
    }

    private fun connectClient(protocolVersion: Int): Result<NetEnvelope?> {
        if (state == NetSessionState.HELLO_SENT || state == NetSessionState.CONNECTED) {
            return failure(NetErrorCode.UNEXPECTED_MESSAGE, "Client session is already connected")
        }
        if (state == NetSessionState.CLOSED) {
            return failure(NetErrorCode.DISCONNECTED, "Client session is closed")
        }
        resetConnection()

        val sequence = nextOutgoingSequence
        if (sequence == Long.MAX_VALUE) {
            return failure(NetErrorCode.SEQUENCE_OVERFLOW, "Outgoing sequence is exhausted")
        }
        val envelope = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = NetPayloadType.CLIENT_HELLO,
            sessionId = "",
            playerId = playerId,
            sequence = sequence,
            tick = tick,
            payload = ClientHello(
                protocolVersion = protocolVersion,
                playerName = playerName,
                authToken = authToken,
                capabilityToken = capabilityToken,
                spectator = spectatorClaim,
            ),
        )
        val validation = NetJson.validate(envelope)
        if (validation is Result.Failure) return validation

        val sent = transport.send(envelope)
        if (sent is Result.Failure) return sent
        nextOutgoingSequence = sequence + 1
        state = NetSessionState.HELLO_SENT
        return Result.Success(envelope)
    }

    private fun receiveClientHello(
        envelope: NetEnvelope,
        hello: ClientHello,
    ): Result<NetEvent> {
        if (role != NetRole.SERVER) {
            return unexpected(envelope.payload.type)
        }
        // Authenticate before allocating a session, mutating counters or touching world state.
        // A missing token and a wrong token use different stable codes, but neither response
        // reveals the configured value.
        if (authToken != null) {
            val provided = hello.authToken
            if (provided == null) {
                return failure(NetErrorCode.AUTH_REQUIRED, "Authentication token is required")
            }
            if (!NetAuth.matches(authToken, provided)) {
                return failure(NetErrorCode.AUTH_FAILED, "Authentication failed")
            }
        }
        // Every hello starts a fresh session, which is also the reconnect path.
        resetConnection()
        peerCapabilityToken = hello.capabilityToken
        peerSpectator = hello.spectator
        state = NetSessionState.LISTENING

        inboundSequenceError(envelope.sequence)?.let { return Result.Failure(it) }
        if (hello.protocolVersion != protocolVersion) {
            return failure(
                NetErrorCode.PROTOCOL_VERSION_MISMATCH,
                "Client protocol ${hello.protocolVersion} does not match server protocol " +
                    "$protocolVersion",
            )
        }
        if (handshakes == Long.MAX_VALUE) {
            return failure(NetErrorCode.SEQUENCE_OVERFLOW, "Handshake counter is exhausted")
        }
        handshakes += 1
        sessionId = "$sessionIdPrefix-$handshakes"
        tick = envelope.tick

        val welcome = ServerWelcome(
            sessionId = sessionId,
            tick = tick,
            seed = baseSeed,
        )
        val sequence = nextOutgoingSequence
        if (sequence == Long.MAX_VALUE) {
            return failure(NetErrorCode.SEQUENCE_OVERFLOW, "Outgoing sequence is exhausted")
        }
        val welcomeEnvelope = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = NetPayloadType.SERVER_WELCOME,
            sessionId = sessionId,
            playerId = playerId,
            sequence = sequence,
            tick = tick,
            payload = welcome,
        )
        val validation = NetJson.validate(welcomeEnvelope)
        if (validation is Result.Failure) return validation

        val sent = transport.send(welcomeEnvelope)
        if (sent is Result.Failure) return sent
        nextOutgoingSequence = sequence + 1
        lastInboundSequence = envelope.sequence
        state = NetSessionState.CONNECTED
        applicationPeerPlayerId = envelope.playerId
        return Result.Success(NetEvent.Connected(sessionId, tick, baseSeed))
    }

    private fun receiveServerWelcome(
        envelope: NetEnvelope,
        welcome: ServerWelcome,
    ): Result<NetEvent> {
        if (role != NetRole.CLIENT) {
            return unexpected(envelope.payload.type)
        }
        if (state != NetSessionState.HELLO_SENT) {
            return failure(
                NetErrorCode.UNEXPECTED_MESSAGE,
                "ServerWelcome is only valid after ClientHello (state=$state)",
            )
        }
        inboundSequenceError(envelope.sequence)?.let { return Result.Failure(it) }
        if (welcome.sessionId.isBlank()) {
            return failure(NetErrorCode.INVALID_FIELD, "ServerWelcome sessionId must not be blank")
        }
        if (envelope.sessionId != welcome.sessionId) {
            return failure(
                NetErrorCode.SESSION_MISMATCH,
                "ServerWelcome envelope session '${envelope.sessionId}' does not match payload " +
                    "session '${welcome.sessionId}'",
            )
        }

        sessionId = welcome.sessionId
        tick = welcome.tick
        lastInboundSequence = envelope.sequence
        state = NetSessionState.CONNECTED
        applicationPeerPlayerId = envelope.playerId
        return Result.Success(NetEvent.Connected(sessionId, tick, welcome.seed))
    }

    private fun receiveEstablished(
        envelope: NetEnvelope,
        payload: NetPayload,
    ): Result<NetEvent> {
        if (state != NetSessionState.CONNECTED) {
            return failure(
                NetErrorCode.HANDSHAKE_REQUIRED,
                "Handshake is not complete (state=$state)",
            )
        }
        if (envelope.sessionId != sessionId) {
            return failure(
                NetErrorCode.SESSION_MISMATCH,
                "Envelope session '${envelope.sessionId}' does not match session '$sessionId'",
            )
        }
        inboundSequenceError(envelope.sequence)?.let { return Result.Failure(it) }

        return when (payload) {
            is ClientReady -> {
                if (role != NetRole.SERVER) return unexpected(payload.type)
                lastInboundSequence = envelope.sequence
                applicationLaneReady = envelope.playerId == applicationPeerPlayerId
                Result.Success(NetEvent.Ready(envelope.playerId))
            }
            is InputFrame -> {
                if (role != NetRole.SERVER) return unexpected(payload.type)
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.InputReceived(envelope.playerId, payload))
            }
            is Snapshot -> {
                if (role != NetRole.CLIENT) return unexpected(payload.type)
                val expected = NetChecksum.of(payload.state)
                if (payload.checksum != expected) {
                    return failure(
                        NetErrorCode.CHECKSUM_MISMATCH,
                        "Snapshot checksum '${payload.checksum}' does not match '$expected'",
                    )
                }
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.SnapshotReceived(payload))
            }
            is Ack -> {
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.Acknowledged(payload.sequence))
            }
            is Disconnect -> {
                lastInboundSequence = envelope.sequence
                state = NetSessionState.DISCONNECTED
                Result.Success(NetEvent.Disconnected(payload.reason))
            }
            is Ping -> {
                lastInboundSequence = envelope.sequence
                when (val answered = send(Pong(payload.nonce))) {
                    is Result.Failure -> answered
                    is Result.Success -> Result.Success(NetEvent.PingReceived(payload.nonce))
                }
            }
            is Pong -> {
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.PongReceived(payload.nonce))
            }
            is PocketEventsRequest -> {
                if (role != NetRole.SERVER) return unexpected(payload.type)
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.PocketEventsRequested(payload))
            }
            is PocketEventsPage -> {
                if (role != NetRole.CLIENT) return unexpected(payload.type)
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.PocketEventsPageReceived(payload))
            }
            is ApplicationCommandRequest -> {
                if (role != NetRole.SERVER) return unexpected(payload.type)
                if (!applicationLaneReady || envelope.playerId != applicationPeerPlayerId) return failure(NetErrorCode.UNEXPECTED_MESSAGE, "Application command peer not established")
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.ApplicationCommandRequested(payload))
            }
            is ApplicationCommandResult -> {
                if (role != NetRole.CLIENT) return unexpected(payload.type)
                if (!applicationLaneReady || envelope.playerId != applicationPeerPlayerId) return failure(NetErrorCode.UNEXPECTED_MESSAGE, "Application command peer not established")
                lastInboundSequence = envelope.sequence
                Result.Success(NetEvent.ApplicationCommandResultReceived(payload))
            }
            is ClientHello, is ServerWelcome -> unexpected(payload.type)
        }
    }

    private fun inboundSequenceError(sequence: Long): NetProtocolException? {
        if (sequence < 0) {
            return NetProtocolException(
                NetErrorCode.INVALID_SEQUENCE,
                "Sequence must be non-negative, got $sequence",
            )
        }
        val last = lastInboundSequence
        return when {
            sequence == last -> NetProtocolException(
                NetErrorCode.DUPLICATE_SEQUENCE,
                "Duplicate sequence $sequence (last accepted: $last)",
            )
            sequence < last -> NetProtocolException(
                NetErrorCode.OUT_OF_ORDER_SEQUENCE,
                "Out-of-order sequence $sequence (last accepted: $last)",
            )
            last == Long.MAX_VALUE -> NetProtocolException(
                NetErrorCode.SEQUENCE_OVERFLOW,
                "Inbound sequence is exhausted",
            )
            sequence != last + 1 -> NetProtocolException(
                NetErrorCode.OUT_OF_ORDER_SEQUENCE,
                "Out-of-order sequence $sequence (expected ${last + 1})",
            )
            else -> null
        }
    }

    private fun resetConnection() {
        sessionId = ""
        tick = 0L
        nextOutgoingSequence = 0L
        lastInboundSequence = -1L
        peerCapabilityToken = null
        peerSpectator = false
        applicationPeerPlayerId = null
        applicationLaneReady = false
    }

    private fun unexpected(type: NetPayloadType): Result<NetEvent> = failure(
        NetErrorCode.UNEXPECTED_MESSAGE,
        "${role.name.lowercase()} session cannot receive ${type.wireName}",
    )

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))
}

/**
 * Convenience wrapper around a [NetSession] wired to a paired [LoopbackTransport].
 *
 * It exposes the same synchronous API as [NetSession] plus caller-driven delivery. No method
 * sleeps, polls or starts a thread.
 */
class LoopbackSession private constructor(
    val session: NetSession,
    private val transport: LoopbackTransport,
) : AutoCloseable {
    val role: NetRole get() = session.role
    val playerId: String get() = session.playerId
    val sessionId: String get() = session.sessionId
    val tick: Long get() = session.tick
    val state: NetSessionState get() = session.state

    fun connect(protocolVersion: Int = session.protocolVersion): Result<NetEnvelope?> =
        session.connect(protocolVersion)

    fun receive(): Result<NetEvent?> = session.receive()

    fun receive(envelope: NetEnvelope): Result<NetEvent> = session.receive(envelope)

    fun send(payload: NetPayload): Result<NetEnvelope> = session.send(payload)

    fun sendReady(): Result<NetEnvelope> = session.sendReady()

    fun sendPing(nonce: Long = 0L): Result<NetEnvelope> = session.sendPing(nonce)

    fun sendInput(
        commands: List<NetCommand>,
        frameTick: Long = session.tick,
    ): Result<NetEnvelope> = session.sendInput(commands, frameTick)

    fun tick(by: Long = 1L): Result<Long> = session.tick(by)

    /** Delivers everything this endpoint queued to its peer. */
    fun deliver(): Int = transport.deliver()

    fun deliverOne(): Boolean = transport.deliverOne()

    fun pendingInbound(): Int = transport.pendingInbound()

    fun pendingOutbound(): Int = transport.pendingOutbound()

    /** Returns the next queued outbound envelope without delivering it. */
    fun peekOutbound(): NetEnvelope? = transport.peekOutbound()

    override fun close() {
        session.close()
    }

    companion object {
        /** Creates a linked client/server pair. Nothing is delivered until the caller asks. */
        fun pair(
            clientPlayerId: String,
            serverPlayerId: String = "server",
            clientProtocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            serverProtocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
            seed: Long = 0L,
            serverAuthToken: String? = null,
            clientAuthToken: String? = null,
            clientCapabilityToken: String? = null,
            clientSpectator: Boolean = false,
        ): LoopbackPair {
            val (clientTransport, serverTransport) = LoopbackTransport.pair()
            val client = NetSession(
                transport = clientTransport,
                role = NetRole.CLIENT,
                playerId = clientPlayerId,
                protocolVersion = clientProtocolVersion,
                playerName = clientPlayerId,
                baseSeed = seed,
                authToken = clientAuthToken,
                capabilityToken = clientCapabilityToken,
                spectatorClaim = clientSpectator,
            )
            val server = NetSession(
                transport = serverTransport,
                role = NetRole.SERVER,
                playerId = serverPlayerId,
                protocolVersion = serverProtocolVersion,
                playerName = serverPlayerId,
                baseSeed = seed,
                authToken = serverAuthToken,
            )
            return LoopbackPair(
                client = LoopbackSession(client, clientTransport),
                server = LoopbackSession(server, serverTransport),
            )
        }
    }
}

/** Two linked [LoopbackSession] endpoints plus explicit delivery helpers. */
class LoopbackPair internal constructor(
    val client: LoopbackSession,
    val server: LoopbackSession,
) {
    fun deliverClientToServer(): Int = client.deliver()

    fun deliverServerToClient(): Int = server.deliver()

    /**
     * Alternately moves both directions until both outboxes are empty or [maxRounds] is reached.
     * This only moves transport queues; it does not call [NetSession.receive].
     */
    fun pump(maxRounds: Int = 64): Int {
        require(maxRounds >= 0) { "maxRounds must be >= 0" }
        var delivered = 0
        var round = 0
        while (round < maxRounds) {
            val toServer = client.deliver()
            val toClient = server.deliver()
            delivered += toServer + toClient
            if (toServer == 0 && toClient == 0) break
            round += 1
        }
        return delivered
    }
}
