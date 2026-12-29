package org.oncraft.net

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result

/**
 * Canonical JSON reader and writer for [NetEnvelope].
 *
 * The writer emits compact UTF-8 JSON with a fixed field order, command payload maps sorted by
 * key, and no dependency on the platform line separator. The reader ignores unknown fields, which
 * keeps additive evolution safe, but rejects a missing or unsupported schema version, an unknown
 * message type, malformed numbers, and envelope/payload inconsistencies.
 *
 * Writer and reader return core [Result] values. Failures carry [NetProtocolException] with a
 * stable [NetErrorCode].
 */
object NetJson {
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)

    private val NON_FINITE_TEXT = setOf("NaN", "Infinity", "-Infinity", "+Infinity")

    /** Wire limits of an effect command; the control layer may be stricter. */
    const val MAX_EFFECT_PARAMS: Int = 16
    const val MAX_EFFECT_PARAM_CHARS: Int = 512
    const val MAX_POCKET_EVENTS_PAGE_SIZE: Int = 32
    const val MAX_POCKET_EVENT_PAYLOAD_CHARS: Int = 512
    const val MAX_POCKET_EVENT_ID_CHARS: Int = 128
    const val MAX_POCKET_ID_CHARS: Int = 256
    private const val MAX_APPLICATION_ENVELOPE_BYTES: Int = 16 * 1024
    private val strictDuplicateMapper: ObjectMapper = ObjectMapper(
        com.fasterxml.jackson.core.JsonFactory()
            .configure(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION, true)
    ).registerModule(KotlinModule.Builder().build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    /** Serializes [envelope] to canonical compact JSON. */
    fun encode(envelope: NetEnvelope): Result<String> = try {
        validateOrThrow(envelope)
        val encoded = mapper.writeValueAsString(envelopeToNode(envelope))
        if ((envelope.type == NetPayloadType.APPLICATION_COMMAND_REQUEST || envelope.type == NetPayloadType.APPLICATION_COMMAND_RESULT) && encoded.toByteArray(Charsets.UTF_8).size > MAX_APPLICATION_ENVELOPE_BYTES) throw error(NetErrorCode.INVALID_FIELD, "Application command envelope exceeds bound")
        Result.Success(encoded)
    } catch (e: NetProtocolException) {
        Result.Failure(e)
    } catch (e: Exception) {
        Result.Failure(
            NetProtocolException(
                NetErrorCode.INVALID_JSON,
                "Net JSON write failed: ${e.message}",
                e,
            ),
        )
    }

    /** Serializes [envelope] to canonical UTF-8 bytes. */
    fun encodeBytes(envelope: NetEnvelope): Result<ByteArray> =
        encode(envelope).map { it.toByteArray(Charsets.UTF_8) }

    /** Parses and validates a JSON envelope. */
    fun decode(json: String): Result<NetEnvelope> = try {
        Result.Success(decodeOrThrow(json))
    } catch (e: NetProtocolException) {
        Result.Failure(e)
    } catch (e: JsonProcessingException) {
        Result.Failure(
            NetProtocolException(
                NetErrorCode.INVALID_JSON,
                "Net JSON is invalid: ${e.originalMessage}",
                e,
            ),
        )
    } catch (e: Exception) {
        Result.Failure(
            NetProtocolException(
                NetErrorCode.INVALID_JSON,
                "Net envelope decode failed: ${e.message}",
                e,
            ),
        )
    }

    /** Parses and validates a UTF-8 encoded JSON envelope. */
    fun decodeBytes(bytes: ByteArray): Result<NetEnvelope> =
        decode(bytes.toString(Charsets.UTF_8))

    /** Structural and semantic validation without consuming or producing JSON. */
    fun validate(envelope: NetEnvelope): Result<Unit> = try {
        validateOrThrow(envelope)
        Result.Success(Unit)
    } catch (e: NetProtocolException) {
        Result.Failure(e)
    }

    private fun decodeOrThrow(json: String): NetEnvelope {
        if (json.isBlank()) {
            throw error(NetErrorCode.INVALID_JSON, "Net envelope JSON is empty")
        }
        val root = mapper.readTree(json) as? ObjectNode
            ?: throw error(NetErrorCode.INVALID_JSON, "Net envelope JSON root must be an object")

        val schemaNode = root.get("schemaVersion")
            ?: throw error(
                NetErrorCode.MISSING_FIELD,
                "Net envelope is missing required field 'schemaVersion'",
            )
        if (!schemaNode.isIntegralNumber || !schemaNode.canConvertToInt()) {
            throw error(
                NetErrorCode.INVALID_FIELD,
                "Net envelope field 'schemaVersion' must be an integer",
            )
        }
        val schemaVersion = schemaNode.intValue()
        if (schemaVersion != NetProtocol.CURRENT_VERSION) {
            throw error(
                NetErrorCode.UNSUPPORTED_VERSION,
                "Unsupported network schema version $schemaVersion " +
                    "(supported: ${NetProtocol.CURRENT_VERSION})",
            )
        }

        val typeText = root.requiredText("type")
        val type = NetPayloadType.fromWireName(typeText)
            ?: throw error(
                NetErrorCode.UNKNOWN_MESSAGE_TYPE,
                "Unknown network message type '$typeText'",
            )
        // For new application-command types only: scoped strict duplicate-field parse before second parse/use.
        if (type == NetPayloadType.APPLICATION_COMMAND_REQUEST || type == NetPayloadType.APPLICATION_COMMAND_RESULT) {
            if (json.toByteArray(Charsets.UTF_8).size > MAX_APPLICATION_ENVELOPE_BYTES) {
                throw error(NetErrorCode.INVALID_FIELD, "Application command envelope exceeds bound")
            }
            try {
                strictDuplicateMapper.readTree(json)
            } catch (e: NetProtocolException) {
                throw e
            } catch (e: Exception) {
                throw error(NetErrorCode.INVALID_JSON, "Application command JSON is invalid")
            }
        }
        if (type == NetPayloadType.APPLICATION_COMMAND_REQUEST || type == NetPayloadType.APPLICATION_COMMAND_RESULT) rejectUnknownFields(root, setOf("schemaVersion", "type", "sessionId", "playerId", "sequence", "tick", "payload"), "application command envelope")
        val sessionId = root.requiredText("sessionId")
        val playerId = root.requiredText("playerId")
        val sequence = root.requiredNonNegativeLong("sequence", NetErrorCode.INVALID_SEQUENCE)
        val tick = root.requiredNonNegativeLong("tick", NetErrorCode.INVALID_TICK)
        val payload = decodePayload(type, root.requiredObject("payload"))

        val envelope = NetEnvelope(
            schemaVersion = schemaVersion,
            type = type,
            sessionId = sessionId,
            playerId = playerId,
            sequence = sequence,
            tick = tick,
            payload = payload,
        )
        validateOrThrow(envelope)
        return envelope
    }

    private fun decodePayload(type: NetPayloadType, node: ObjectNode): NetPayload = when (type) {
        NetPayloadType.CLIENT_HELLO -> ClientHello(
            protocolVersion = node.requiredPositiveInt("protocolVersion"),
            playerName = node.requiredText("playerName"),
            authToken = node.optionalText("authToken"),
            capabilityToken = node.optionalText("capabilityToken"),
            spectator = node.optionalBoolean("spectator"),
        )
        NetPayloadType.SERVER_WELCOME -> ServerWelcome(
            sessionId = node.requiredText("sessionId"),
            tick = node.requiredNonNegativeLong("tick", NetErrorCode.INVALID_TICK),
            seed = node.requiredLong("seed"),
        )
        NetPayloadType.CLIENT_READY -> ClientReady
        NetPayloadType.INPUT_FRAME -> InputFrame(
            tick = node.requiredNonNegativeLong("tick", NetErrorCode.INVALID_TICK),
            sequence = node.requiredNonNegativeLong("sequence", NetErrorCode.INVALID_SEQUENCE),
            commands = node.requiredArray("commands").mapIndexed { index, command ->
                decodeCommand(command, index)
            },
        )
        NetPayloadType.SNAPSHOT -> Snapshot(
            tick = node.requiredNonNegativeLong("tick", NetErrorCode.INVALID_TICK),
            checksum = node.requiredText("checksum"),
            state = node.optionalText("state"),
        )
        NetPayloadType.ACK -> Ack(
            sequence = node.requiredNonNegativeLong("sequence", NetErrorCode.INVALID_SEQUENCE),
        )
        NetPayloadType.DISCONNECT -> Disconnect(reason = node.requiredText("reason"))
        NetPayloadType.PING -> Ping(nonce = node.requiredLong("nonce"))
        NetPayloadType.PONG -> Pong(nonce = node.requiredLong("nonce"))
        NetPayloadType.POCKET_EVENTS_REQUEST -> {
            rejectUnknownFields(node, setOf("requestId", "cursor", "limit", "scope"), "pocketEventsRequest")
            PocketEventsRequest(
                requestId = node.requiredLong("requestId"),
                cursor = node.requiredLong("cursor"),
                limit = node.requiredInt("limit"),
                scope = decodePocketEventsScope(node.requiredText("scope")),
            )
        }
        NetPayloadType.POCKET_EVENTS_PAGE -> {
            rejectUnknownFields(
                node,
                setOf("requestId", "cursor", "nextSequence", "gap", "denied", "oldestRetainedSequence", "pocketId", "pocketGeneration", "scope", "events"),
                "pocketEventsPage",
            )
            PocketEventsPage(
                requestId = node.requiredLong("requestId"),
                cursor = node.requiredLong("cursor"),
                nextSequence = node.requiredLong("nextSequence"),
                gap = node.requiredBoolean("gap"),
                denied = node.optionalBoolean("denied"),
                oldestRetainedSequence = node.optionalLong("oldestRetainedSequence"),
                pocketId = node.optionalText("pocketId"),
                pocketGeneration = node.optionalLong("pocketGeneration"),
                scope = decodePocketEventsScope(node.requiredText("scope")),
                events = node.requiredArray("events").also { if(it.size() > MAX_POCKET_EVENTS_PAGE_SIZE) throw error(NetErrorCode.INVALID_FIELD, "Pocket events page too large") }.mapIndexed { index, event -> decodePocketEventRecord(event, index) },
            )
        }
        NetPayloadType.APPLICATION_COMMAND_REQUEST -> {
            rejectUnknownFields(node, setOf("requestId", "commandId", "commandType", "pocketId", "pocketGeneration", "payload"), "applicationCommandRequest")
            ApplicationCommandRequest(
                requestId = node.requiredLong("requestId"),
                commandId = node.requiredText("commandId"),
                commandType = node.requiredText("commandType"),
                pocketId = node.requiredText("pocketId"),
                pocketGeneration = node.requiredLong("pocketGeneration"),
                payload = node.requiredText("payload"),
            )
        }
        NetPayloadType.APPLICATION_COMMAND_RESULT -> {
            rejectUnknownFields(node, setOf("requestId", "commandId", "status", "outcomeCode", "committedHostTick", "payload"), "applicationCommandResult")
            if ((node.has("committedHostTick") && node.get("committedHostTick").isNull) || (node.has("payload") && node.get("payload").isNull)) throw error(NetErrorCode.INVALID_FIELD, "Optional application result fields must be absent, not null")
            ApplicationCommandResult(
                requestId = node.requiredLong("requestId"),
                commandId = node.requiredText("commandId"),
                status = decodeApplicationCommandStatus(node.requiredText("status")),
                outcomeCode = node.requiredText("outcomeCode"),
                committedHostTick = node.optionalLong("committedHostTick"),
                payload = node.optionalText("payload"),
            )
        }
    }

    private fun decodeCommand(node: JsonNode, index: Int): NetCommand {
        val command = node as? ObjectNode
            ?: throw error(NetErrorCode.INVALID_FIELD, "commands[$index] must be an object")
        val type = command.requiredText("type")
        if (type.isBlank()) {
            throw error(NetErrorCode.INVALID_FIELD, "commands[$index].type must not be blank")
        }
        val payload = decodeStringMap(command.get("payload"), "commands[$index].payload")
        val params = if (command.has("params")) {
            decodeStringMap(command.get("params"), "commands[$index].params")
        } else {
            null
        }
        return NetCommand(
            type = type,
            payload = payload,
            effectId = command.optionalText("effectId"),
            commandId = command.optionalText("commandId"),
            params = params,
        )
    }

    private fun decodeStringMap(node: JsonNode?, path: String): Map<String, String> {
        return when {
            node == null || node.isNull -> emptyMap()
            node.isObject -> {
                val sorted = sortedMapOf<String, String>()
                val fields = node.fields()
                while (fields.hasNext()) {
                    val (key, value) = fields.next()
                    if (key.isBlank()) {
                        throw error(
                            NetErrorCode.INVALID_FIELD,
                            "$path contains a blank key",
                        )
                    }
                    if (!value.isTextual) {
                        throw error(
                            NetErrorCode.INVALID_FIELD,
                            "$path['$key'] must be a string",
                        )
                    }
                    sorted[key] = value.textValue()
                }
                sorted
            }
            else -> throw error(
                NetErrorCode.INVALID_FIELD,
                "$path must be an object",
            )
        }
    }

    private fun validateOrThrow(envelope: NetEnvelope) {
        if (envelope.schemaVersion != NetProtocol.CURRENT_VERSION) {
            throw error(
                NetErrorCode.UNSUPPORTED_VERSION,
                "Unsupported network schema version ${envelope.schemaVersion} " +
                    "(supported: ${NetProtocol.CURRENT_VERSION})",
            )
        }
        if (envelope.type != envelope.payload.type) {
            throw error(
                NetErrorCode.INVALID_FIELD,
                "Envelope type '${envelope.type.wireName}' does not match payload type " +
                    "'${envelope.payload.type.wireName}'",
            )
        }
        if (envelope.playerId.isBlank()) {
            throw error(NetErrorCode.INVALID_FIELD, "Envelope playerId must not be blank")
        }
        if (envelope.sequence < 0) {
            throw error(
                NetErrorCode.INVALID_SEQUENCE,
                "Envelope sequence must be non-negative, got ${envelope.sequence}",
            )
        }
        if (envelope.tick < 0) {
            throw error(
                NetErrorCode.INVALID_TICK,
                "Envelope tick must be non-negative, got ${envelope.tick}",
            )
        }

        when (val payload = envelope.payload) {
            is ClientHello -> {
                if (envelope.sessionId.isNotEmpty()) {
                    throw error(
                        NetErrorCode.INVALID_FIELD,
                        "ClientHello must not carry a session id, got '${envelope.sessionId}'",
                    )
                }
                if (payload.protocolVersion < 1) {
                    throw error(
                        NetErrorCode.INVALID_FIELD,
                        "ClientHello protocolVersion must be >= 1, got ${payload.protocolVersion}",
                    )
                }
                if (payload.playerName.isBlank()) {
                    throw error(NetErrorCode.INVALID_FIELD, "ClientHello playerName must not be blank")
                }
                NetAuth.validateToken(payload.authToken).getOrThrow()
                val capabilityToken = payload.capabilityToken
                if (capabilityToken != null && capabilityToken.isBlank()) {
                    throw error(
                        NetErrorCode.INVALID_FIELD,
                        "ClientHello capabilityToken must be absent or non-blank",
                    )
                }
                NetAuth.validateToken(capabilityToken).getOrThrow()
            }
            is ServerWelcome -> {
                if (payload.sessionId.isBlank()) {
                    throw error(NetErrorCode.INVALID_FIELD, "ServerWelcome sessionId must not be blank")
                }
                if (envelope.sessionId != payload.sessionId) {
                    throw error(
                        NetErrorCode.SESSION_MISMATCH,
                        "ServerWelcome envelope session '${envelope.sessionId}' does not match " +
                            "payload session '${payload.sessionId}'",
                    )
                }
                if (payload.tick < 0) {
                    throw error(
                        NetErrorCode.INVALID_TICK,
                        "ServerWelcome tick must be non-negative, got ${payload.tick}",
                    )
                }
            }
            ClientReady -> requireSession(envelope, "ClientReady")
            is InputFrame -> {
                requireSession(envelope, "InputFrame")
                if (payload.tick < 0) {
                    throw error(
                        NetErrorCode.INVALID_TICK,
                        "InputFrame tick must be non-negative, got ${payload.tick}",
                    )
                }
                if (payload.sequence < 0) {
                    throw error(
                        NetErrorCode.INVALID_SEQUENCE,
                        "InputFrame sequence must be non-negative, got ${payload.sequence}",
                    )
                }
                if (payload.sequence != envelope.sequence) {
                    throw error(
                        NetErrorCode.INVALID_SEQUENCE,
                        "InputFrame sequence ${payload.sequence} does not match envelope sequence " +
                            "${envelope.sequence}",
                    )
                }
                payload.commands.forEachIndexed { index, command -> validateCommand(command, index) }
            }
            is Snapshot -> {
                requireSession(envelope, "Snapshot")
                if (payload.tick < 0) {
                    throw error(
                        NetErrorCode.INVALID_TICK,
                        "Snapshot tick must be non-negative, got ${payload.tick}",
                    )
                }
                if (payload.checksum.isBlank()) {
                    throw error(NetErrorCode.INVALID_FIELD, "Snapshot checksum must not be blank")
                }
            }
            is Ack -> {
                requireSession(envelope, "Ack")
                if (payload.sequence < 0) {
                    throw error(
                        NetErrorCode.INVALID_SEQUENCE,
                        "Ack sequence must be non-negative, got ${payload.sequence}",
                    )
                }
            }
            is Disconnect -> {
                // An empty session id is tolerated so a peer can explain why a handshake failed.
            }
            is Ping -> requireSession(envelope, "Ping")
            is Pong -> requireSession(envelope, "Pong")
            is ApplicationCommandRequest -> {
                requireSession(envelope, "ApplicationCommandRequest")
                if (payload.requestId !in 1L until Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandRequest requestId must be in 1..${Long.MAX_VALUE - 1}")
                if (!ApplicationCommandRequest.COMMAND_ID_REGEX.matches(payload.commandId)) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandRequest commandId is invalid")
                }
                if (!ApplicationCommandRequest.COMMAND_TYPE_REGEX.matches(payload.commandType)) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandRequest commandType is invalid")
                }
                if (payload.commandType.substringBefore('.') in setOf("effect", "admin", "director")) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandRequest commandType is reserved")
                }
                val pocketId = payload.pocketId.trim()
                if (pocketId.isEmpty() || pocketId != payload.pocketId || pocketId.length > ApplicationCommandRequest.MAX_POCKET_ID_CHARS || hasUnpairedSurrogate(pocketId)) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandRequest pocketId is invalid")
                }
                if (payload.pocketGeneration < 0L || payload.pocketGeneration == Long.MAX_VALUE) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandRequest pocketGeneration is invalid")
                }
                validateUtf8Payload("ApplicationCommandRequest payload", payload.payload, ApplicationCommandRequest.MAX_PAYLOAD_UTF8_BYTES)
            }
            is ApplicationCommandResult -> {
                requireSession(envelope, "ApplicationCommandResult")
                if (payload.requestId !in 1L until Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandResult requestId must be in 1..${Long.MAX_VALUE - 1}")
                if (!ApplicationCommandRequest.COMMAND_ID_REGEX.matches(payload.commandId)) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandResult commandId is invalid")
                }
                if (!ApplicationCommandResult.OUTCOME_CODE_REGEX.matches(payload.outcomeCode)) {
                    throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandResult outcomeCode is invalid")
                }
                val tick = payload.committedHostTick
                when (payload.status) {
                    ApplicationCommandStatus.ACCEPTED -> {
                        if (tick == null || tick < 0L || tick == Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "Accepted ApplicationCommandResult requires committedHostTick >= 0")
                    }
                    ApplicationCommandStatus.UNAVAILABLE, ApplicationCommandStatus.STALE_LOCATION -> {
                        if (tick != null) throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandResult committedHostTick must be absent for ${payload.status.wireName}")
                        if (payload.payload != null) throw error(NetErrorCode.INVALID_FIELD, "ApplicationCommandResult payload must be absent for ${payload.status.wireName}")
                    }
                    ApplicationCommandStatus.REJECTED -> {
                        if (tick != null) throw error(NetErrorCode.INVALID_FIELD, "Rejected ApplicationCommandResult must not include committedHostTick")
                    }
                }
                payload.payload?.let { validateUtf8Payload("ApplicationCommandResult payload", it, ApplicationCommandResult.MAX_PAYLOAD_UTF8_BYTES) }
            }
            is PocketEventsRequest -> {
                requireSession(envelope, "PocketEventsRequest")
                if (payload.requestId !in 1L until Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsRequest requestId must be >= 1")
                if (payload.cursor !in 1L until Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsRequest cursor must be >= 1")
                if (payload.limit !in 1..MAX_POCKET_EVENTS_PAGE_SIZE) {
                    throw error(NetErrorCode.INVALID_FIELD, "PocketEventsRequest limit must be in 1..$MAX_POCKET_EVENTS_PAGE_SIZE")
                }
            }
            is PocketEventsPage -> {
                requireSession(envelope, "PocketEventsPage")
                if (payload.requestId !in 1L until Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage requestId must be >= 1")
                if (payload.cursor !in 1L until Long.MAX_VALUE) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage cursor must be >= 1")
                if (payload.nextSequence < 1L) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage nextSequence must be >= 1")
                if (payload.denied && payload.events.isNotEmpty()) throw error(NetErrorCode.INVALID_FIELD, "Denied PocketEventsPage must not contain events")
                if (payload.nextSequence < payload.cursor) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage nextSequence must be >= cursor")
                val oldest = payload.oldestRetainedSequence
                if (oldest != null && oldest < 1L) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage oldestRetainedSequence must be >= 1")
                if (payload.events.size > MAX_POCKET_EVENTS_PAGE_SIZE) {
                    throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage events must be <= $MAX_POCKET_EVENTS_PAGE_SIZE")
                }
                if (payload.denied) {
                    if (payload.scope != PocketEventsScope.CURRENT_POCKET || payload.pocketId != null || payload.pocketGeneration != null || oldest != null || payload.gap || payload.nextSequence != payload.cursor || payload.events.isNotEmpty())
                        throw error(NetErrorCode.INVALID_FIELD, "Denied page must be empty and carry no scope metadata")
                } else if (payload.scope == PocketEventsScope.CURRENT_POCKET) {
                    if (payload.pocketId.isNullOrBlank() || payload.pocketId.length > MAX_POCKET_ID_CHARS) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage pocketId is required for CURRENT_POCKET")
                    val gen = payload.pocketGeneration ?: throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage pocketGeneration is required for CURRENT_POCKET")
                    if (gen < 0L) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage pocketGeneration must be >= 0")
                } else {
                    if (payload.pocketId != null) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage pocketId must be absent for CAMPAIGN")
                    if (payload.pocketGeneration != null) throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage pocketGeneration must be absent for CAMPAIGN")
                }
                if (!payload.denied) {
                    if (payload.gap != (oldest != null && payload.cursor < oldest))
                        throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage gap inconsistent with retained window")
                    if (oldest == null && (payload.events.isNotEmpty() || payload.nextSequence != payload.cursor))
                        throw error(NetErrorCode.INVALID_FIELD, "Empty journal page must not advance cursor")
                    if (oldest != null && payload.nextSequence < maxOf(oldest, payload.cursor))
                        throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage nextSequence before retained window")
                }
                var lastSeq = maxOf(payload.cursor, oldest ?: payload.cursor) - 1L
                var lastTick = -1L
                payload.events.forEachIndexed { index, event ->
                    if (event.sequence < 1L) throw error(NetErrorCode.INVALID_FIELD, "events[$index].sequence must be >= 1")
                    if (event.hostTick < 0L) throw error(NetErrorCode.INVALID_TICK, "events[$index].hostTick must be >= 0")
                    if (event.localTick < 0L) throw error(NetErrorCode.INVALID_TICK, "events[$index].localTick must be >= 0")
                    if (event.sourcePocketId.isBlank() || event.sourcePocketId.length > MAX_POCKET_ID_CHARS) throw error(NetErrorCode.INVALID_FIELD, "events[$index].sourcePocketId must not be blank")
                    if (event.eventId.isBlank() || event.eventId.length > MAX_POCKET_EVENT_ID_CHARS) throw error(NetErrorCode.INVALID_FIELD, "events[$index].eventId must not be blank")
                    if (event.type.isBlank() || event.type.length > MAX_POCKET_EVENT_ID_CHARS) throw error(NetErrorCode.INVALID_FIELD, "events[$index].type must not be blank")
                    if (event.payload.length > MAX_POCKET_EVENT_PAYLOAD_CHARS) throw error(NetErrorCode.INVALID_FIELD, "events[$index].payload too long")
                    if (event.scope.isBlank()) throw error(NetErrorCode.INVALID_FIELD, "events[$index].scope must not be blank")
                    if (event.sequence < payload.cursor) throw error(NetErrorCode.INVALID_FIELD, "events[$index].sequence must be >= cursor")
                    if (event.sequence <= lastSeq) throw error(NetErrorCode.INVALID_FIELD, "events[$index].sequence must be strictly ordered")
                    if(event.hostTick < lastTick || event.localTick > event.hostTick) throw error(NetErrorCode.INVALID_TICK, "Pocket event ticks must be coherent")
                    lastTick = event.hostTick
                    lastSeq = event.sequence
                    if (payload.scope == PocketEventsScope.CAMPAIGN && event.scope != "CAMPAIGN") {
                        throw error(NetErrorCode.INVALID_FIELD, "events[$index].scope must be CAMPAIGN for campaign page")
                    }
                    if (payload.scope == PocketEventsScope.CURRENT_POCKET && event.scope == "LOCAL_POCKET") {
                        val pid = payload.pocketId
                        if (pid == null || event.sourcePocketId != pid) {
                            throw error(NetErrorCode.INVALID_FIELD, "events[$index] local event sourcePocketId must match current pocket")
                        }
                    }
                    if (payload.scope == PocketEventsScope.CURRENT_POCKET && event.scope != "LOCAL_POCKET" && event.scope != "CAMPAIGN") {
                        throw error(NetErrorCode.INVALID_FIELD, "events[$index].scope has unknown value '${event.scope}'")
                    }
                }
                if (payload.events.isNotEmpty() && payload.nextSequence <= payload.events.last().sequence) {
                    throw error(NetErrorCode.INVALID_FIELD, "PocketEventsPage nextSequence must advance past last event")
                }
            }
        }
    }

    private fun requireSession(envelope: NetEnvelope, messageType: String) {
        if (envelope.sessionId.isBlank()) {
            throw error(
                NetErrorCode.SESSION_MISMATCH,
                "$messageType requires a non-empty session id",
            )
        }
    }

    private fun validateCommand(command: NetCommand, index: Int) {
        if (command.type.isBlank()) {
            throw error(NetErrorCode.INVALID_FIELD, "commands[$index].type must not be blank")
        }
        command.payload.forEach { (key, _) ->
            if (key.isBlank()) {
                throw error(
                    NetErrorCode.INVALID_FIELD,
                    "commands[$index].payload contains a blank key",
                )
            }
        }
        val hasEffectFields =
            command.effectId != null || command.commandId != null || command.params != null
        if (!command.isEffect) {
            if (hasEffectFields) {
                throw error(
                    NetErrorCode.INVALID_FIELD,
                    "commands[$index] carries effect fields but type is '${command.type}'",
                )
            }
            return
        }
        validateEffectCommand(command, index)
    }

    private fun validateEffectCommand(command: NetCommand, index: Int) {
        val effectId = command.effectId
        if (effectId.isNullOrBlank()) {
            throw error(
                NetErrorCode.MISSING_FIELD,
                "commands[$index].effectId is required for an effect command",
            )
        }
        if (effectId.length > NetCommand.MAX_ID_CHARS) {
            throw error(
                NetErrorCode.INVALID_FIELD,
                "commands[$index].effectId is ${effectId.length} characters, " +
                    "limit is ${NetCommand.MAX_ID_CHARS}",
            )
        }
        val commandId = command.commandId
        if (commandId.isNullOrBlank()) {
            throw error(
                NetErrorCode.MISSING_FIELD,
                "commands[$index].commandId is required for an effect command",
            )
        }
        if (commandId.length > NetCommand.MAX_ID_CHARS) {
            throw error(
                NetErrorCode.INVALID_FIELD,
                "commands[$index].commandId is ${commandId.length} characters, " +
                    "limit is ${NetCommand.MAX_ID_CHARS}",
            )
        }
        val params = command.params
            ?: throw error(
                NetErrorCode.MISSING_FIELD,
                "commands[$index].params is required for an effect command",
            )
        if (params.size > MAX_EFFECT_PARAMS) {
            throw error(
                NetErrorCode.INVALID_FIELD,
                "commands[$index].params has ${params.size} entries, limit is $MAX_EFFECT_PARAMS",
            )
        }
        params.forEach { (key, value) ->
            if (key.isBlank()) {
                throw error(
                    NetErrorCode.INVALID_FIELD,
                    "commands[$index].params contains a blank key",
                )
            }
            if (key.length > MAX_EFFECT_PARAM_CHARS || value.length > MAX_EFFECT_PARAM_CHARS) {
                throw error(
                    NetErrorCode.INVALID_FIELD,
                    "commands[$index].params['$key'] is longer than $MAX_EFFECT_PARAM_CHARS characters",
                )
            }
        }
    }

    private fun envelopeToNode(envelope: NetEnvelope): ObjectNode {
        val root = mapper.createObjectNode()
        root.put("schemaVersion", envelope.schemaVersion)
        root.put("type", envelope.type.wireName)
        root.put("sessionId", envelope.sessionId)
        root.put("playerId", envelope.playerId)
        root.put("sequence", envelope.sequence)
        root.put("tick", envelope.tick)
        root.set<ObjectNode>("payload", payloadToNode(envelope.payload))
        return root
    }

    private fun payloadToNode(payload: NetPayload): ObjectNode {
        val node = mapper.createObjectNode()
        when (payload) {
            is ClientHello -> {
                node.put("protocolVersion", payload.protocolVersion)
                node.put("playerName", payload.playerName)
                payload.authToken?.let { node.put("authToken", it) }
                payload.capabilityToken?.let { node.put("capabilityToken", it) }
                if (payload.spectator) node.put("spectator", true)
            }
            is ServerWelcome -> {
                node.put("sessionId", payload.sessionId)
                node.put("tick", payload.tick)
                node.put("seed", payload.seed)
            }
            ClientReady -> {
                // Empty object.
            }
            is InputFrame -> {
                node.put("tick", payload.tick)
                node.put("sequence", payload.sequence)
                val commands = node.putArray("commands")
                payload.commands.forEach { commands.add(commandToNode(it)) }
            }
            is Snapshot -> {
                node.put("tick", payload.tick)
                node.put("checksum", payload.checksum)
                payload.state?.let { node.put("state", it) }
            }
            is Ack -> node.put("sequence", payload.sequence)
            is Disconnect -> node.put("reason", payload.reason)
            is Ping -> node.put("nonce", payload.nonce)
            is Pong -> node.put("nonce", payload.nonce)
            is ApplicationCommandRequest -> {
                node.put("requestId", payload.requestId)
                node.put("commandId", payload.commandId)
                node.put("commandType", payload.commandType)
                node.put("pocketId", payload.pocketId)
                node.put("pocketGeneration", payload.pocketGeneration)
                node.put("payload", payload.payload)
            }
            is ApplicationCommandResult -> {
                node.put("requestId", payload.requestId)
                node.put("commandId", payload.commandId)
                node.put("status", payload.status.wireName)
                node.put("outcomeCode", payload.outcomeCode)
                payload.committedHostTick?.let { node.put("committedHostTick", it) }
                payload.payload?.let { node.put("payload", it) }
            }
            is PocketEventsRequest -> {
                node.put("requestId", payload.requestId)
                node.put("cursor", payload.cursor)
                node.put("limit", payload.limit)
                node.put("scope", payload.scope.wireName)
            }
            is PocketEventsPage -> {
                node.put("requestId", payload.requestId)
                node.put("cursor", payload.cursor)
                node.put("nextSequence", payload.nextSequence)
                node.put("gap", payload.gap)
                if (payload.denied) node.put("denied", true)
                payload.oldestRetainedSequence?.let { node.put("oldestRetainedSequence", it) }
                payload.pocketId?.let { node.put("pocketId", it) }
                payload.pocketGeneration?.let { node.put("pocketGeneration", it) }
                node.put("scope", payload.scope.wireName)
                val events = node.putArray("events")
                payload.events.forEach { event ->
                    val e = events.addObject()
                    e.put("sequence", event.sequence)
                    e.put("hostTick", event.hostTick)
                    e.put("sourcePocketId", event.sourcePocketId)
                    e.put("localTick", event.localTick)
                    e.put("eventId", event.eventId)
                    e.put("type", event.type)
                    e.put("payload", event.payload)
                    e.put("scope", event.scope)
                }
            }
        }
        return node
    }

    private fun commandToNode(command: NetCommand): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("type", command.type)
        command.effectId?.let { node.put("effectId", it) }
        command.commandId?.let { node.put("commandId", it) }
        command.params?.let { params ->
            val paramsNode = node.putObject("params")
            params.toSortedMap().forEach { (key, value) -> paramsNode.put(key, value) }
        }
        val payload = node.putObject("payload")
        command.payload.toSortedMap().forEach { (key, value) -> payload.put(key, value) }
        return node
    }

    private fun ObjectNode.requiredNode(field: String): JsonNode {
        val node = get(field)
        if (node == null || node.isNull) {
            throw error(
                NetErrorCode.MISSING_FIELD,
                "Net envelope is missing required field '$field'",
            )
        }
        return node
    }

    private fun ObjectNode.requiredObject(field: String): ObjectNode {
        val node = requiredNode(field)
        return node as? ObjectNode
            ?: throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be an object")
    }

    private fun ObjectNode.requiredArray(field: String): ArrayNode {
        val node = requiredNode(field)
        return node as? ArrayNode
            ?: throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be an array")
    }

    private fun ObjectNode.requiredText(field: String): String {
        val node = requiredNode(field)
        if (!node.isTextual) {
            throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be a string")
        }
        return node.textValue()
    }

    private fun ObjectNode.optionalText(field: String): String? {
        val node = get(field) ?: return null
        if (node.isNull) return null
        if (!node.isTextual) {
            throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be a string or null")
        }
        return node.textValue()
    }

    private fun ObjectNode.optionalBoolean(field: String): Boolean {
        val node = get(field) ?: return false
        if (node.isNull) return false
        if (!node.isBoolean) {
            throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be a boolean")
        }
        return node.booleanValue()
    }

    private fun ObjectNode.requiredLong(field: String): Long {
        val node = requiredNode(field)
        rejectNonFiniteText(node, field)
        if (!node.isIntegralNumber || !node.canConvertToLong()) {
            throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be a 64-bit integer")
        }
        return node.longValue()
    }

    private fun ObjectNode.requiredNonNegativeLong(field: String, code: NetErrorCode): Long {
        val node = requiredNode(field)
        if (node.isTextual && node.textValue() in NON_FINITE_TEXT) {
            throw error(code, "Net field '$field' must be an integer, got '${node.textValue()}'")
        }
        if (!node.isIntegralNumber || !node.canConvertToLong()) {
            throw error(code, "Net field '$field' must be a 64-bit integer")
        }
        val value = node.longValue()
        if (value < 0) {
            throw error(code, "Net field '$field' must be non-negative, got $value")
        }
        return value
    }

    private fun ObjectNode.requiredPositiveInt(field: String): Int {
        val node = requiredNode(field)
        rejectNonFiniteText(node, field)
        if (!node.isIntegralNumber || !node.canConvertToInt()) {
            throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be a 32-bit integer")
        }
        val value = node.intValue()
        if (value < 1) {
            throw error(NetErrorCode.INVALID_FIELD, "Net field '$field' must be >= 1, got $value")
        }
        return value
    }

    private fun rejectNonFiniteText(node: JsonNode, field: String) {
        if (node.isTextual && node.textValue() in NON_FINITE_TEXT) {
            throw error(
                NetErrorCode.INVALID_FIELD,
                "Net field '$field' must be an integer, got '${node.textValue()}'",
            )
        }
    }

    private fun decodePocketEventsScope(text: String): PocketEventsScope =
        PocketEventsScope.fromWireName(text)
            ?: throw error(NetErrorCode.INVALID_FIELD, "Unknown pocket events scope '$text'")

    private fun decodeApplicationCommandStatus(text: String): ApplicationCommandStatus =
        ApplicationCommandStatus.fromWireName(text)
            ?: throw error(NetErrorCode.INVALID_FIELD, "Unknown application command status")

    private fun hasUnpairedSurrogate(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate()) {
                val next = text.getOrNull(i + 1)
                if (next == null || !next.isLowSurrogate()) return true
                i += 2
                continue
            }
            if (c.isLowSurrogate()) return true
            i++
        }
        return false
    }

    private fun validateUtf8Payload(field: String, value: String, maxBytes: Int) {
        if (hasUnpairedSurrogate(value)) {
            throw error(NetErrorCode.INVALID_FIELD, "$field contains unpaired surrogate")
        }
        val bytes = value.toByteArray(Charsets.UTF_8).size
        if (bytes > maxBytes) {
            throw error(NetErrorCode.INVALID_FIELD, "$field exceeds $maxBytes UTF-8 bytes")
        }
    }

    private fun decodePocketEventRecord(node: JsonNode, index: Int): PocketEventRecord {
        val obj = node as? ObjectNode
            ?: throw error(NetErrorCode.INVALID_FIELD, "events[$index] must be an object")
        rejectUnknownFields(obj, setOf("sequence","hostTick","sourcePocketId","localTick","eventId","type","payload","scope"), "events[$index]")
        return PocketEventRecord(
            sequence = obj.requiredLong("sequence"),
            hostTick = obj.requiredLong("hostTick"),
            sourcePocketId = obj.requiredText("sourcePocketId"),
            localTick = obj.requiredLong("localTick"),
            eventId = obj.requiredText("eventId"),
            type = obj.requiredText("type"),
            payload = obj.optionalText("payload") ?: "",
            scope = obj.requiredText("scope"),
        )
    }

    private fun ObjectNode.requiredBoolean(field: String): Boolean {
        val node = get(field) ?: throw error(NetErrorCode.MISSING_FIELD, "Net envelope is missing required field '$field'")
        if (!node.isBoolean) throw error(NetErrorCode.INVALID_FIELD, "Net envelope field '$field' must be a boolean")
        return node.booleanValue()
    }


    private fun ObjectNode.requiredInt(field: String): Int {
        val node = get(field) ?: throw error(NetErrorCode.MISSING_FIELD, "Net envelope is missing required field '$field'")
        rejectNonFiniteText(node, field)
        if (!node.isIntegralNumber || !node.canConvertToInt()) {
            throw error(NetErrorCode.INVALID_FIELD, "Net envelope field '$field' must be an integer")
        }
        return node.intValue()
    }

    private fun ObjectNode.optionalLong(field: String): Long? {
        val node = get(field) ?: return null
        if (node.isNull) return null
        rejectNonFiniteText(node, field)
        if (!node.isIntegralNumber || !node.canConvertToLong()) {
            throw error(NetErrorCode.INVALID_FIELD, "Net envelope field '$field' must be an integer")
        }
        return node.longValue()
    }

    private fun rejectUnknownFields(node: ObjectNode, allowed: Set<String>, path: String) {
        val names = node.fieldNames()
        while (names.hasNext()) {
            val name = names.next()
            if (name !in allowed) {
                throw error(NetErrorCode.INVALID_FIELD, "$path contains unknown field '$name'")
            }
        }
    }

    private fun error(
        code: NetErrorCode,
        message: String,
        cause: Throwable? = null,
    ): NetProtocolException = NetProtocolException(code, message, cause)
}
