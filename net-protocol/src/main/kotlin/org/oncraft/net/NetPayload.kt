package org.oncraft.net

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * Wire discriminator carried in [NetEnvelope.type].
 *
 * [wireName] is the exact JSON string. Request and response types are listed explicitly so an
 * unknown or misspelled type is rejected instead of silently ignored.
 */
enum class NetPayloadType(val wireName: String) {
    CLIENT_HELLO("clientHello"),
    SERVER_WELCOME("serverWelcome"),
    CLIENT_READY("clientReady"),
    INPUT_FRAME("inputFrame"),
    SNAPSHOT("snapshot"),
    ACK("ack"),
    DISCONNECT("disconnect"),
    PING("ping"),
    PONG("pong"),
    POCKET_EVENTS_REQUEST("pocketEventsRequest"),
    POCKET_EVENTS_PAGE("pocketEventsPage"),
    APPLICATION_COMMAND_REQUEST("applicationCommandRequest"),
    APPLICATION_COMMAND_RESULT("applicationCommandResult"),
    ;

    companion object {
        fun fromWireName(name: String): NetPayloadType? = entries.firstOrNull { it.wireName == name }
    }
}

/** Explicit scope for owner-read pocket event requests. */
enum class PocketEventsScope(val wireName: String) {
    CAMPAIGN("CAMPAIGN"),
    CURRENT_POCKET("CURRENT_POCKET"),
    ;

    companion object {
        fun fromWireName(name: String): PocketEventsScope? = entries.firstOrNull { it.wireName == name }
    }
}

/**
 * Transport-agnostic payloads of schema v1.
 *
 * The model deliberately contains no gameplay types. Commands are opaque name/value pairs so game
 * rules stay outside this foundation.
 */
sealed interface NetPayload {
    @get:JsonIgnore
    val type: NetPayloadType
}

/**
 * First client message. Sent with an empty envelope session id.
 *
 * [authToken] is an additive, optional shared secret. It is absent (not an empty string) for
 * unauthenticated sessions, so the canonical JSON of a plaintext hello is unchanged. Hosts that
 * require authentication reject a missing token with [NetErrorCode.AUTH_REQUIRED] and a wrong
 * token with [NetErrorCode.AUTH_FAILED] before any world state is created.
 *
 * [capabilityToken] is a second, independent additive bearer: it grants a server-side role for
 * director effects and observation. The hello never states a role; only the host maps the token
 * to a principal. A malformed token is rejected as [NetErrorCode.INVALID_FIELD] before the
 * handshake completes, and the value is never echoed or written to an error message.
 */
@JsonPropertyOrder("protocolVersion", "playerName", "authToken", "capabilityToken")
data class ClientHello @JsonCreator constructor(
    @JsonProperty("protocolVersion") val protocolVersion: Int = NetProtocol.PROTOCOL_VERSION,
    @JsonProperty("playerName") val playerName: String = "",
    @JsonProperty("authToken") val authToken: String? = null,
    @JsonProperty("capabilityToken") val capabilityToken: String? = null,
    @JsonProperty("spectator") val spectator: Boolean = false,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.CLIENT_HELLO
}

/** Server answer to [ClientHello]. Establishes the session id used by every later message. */
@JsonPropertyOrder("sessionId", "tick", "seed")
data class ServerWelcome @JsonCreator constructor(
    @JsonProperty("sessionId") val sessionId: String,
    @JsonProperty("tick") val tick: Long,
    @JsonProperty("seed") val seed: Long,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.SERVER_WELCOME
}

/** Empty client message confirming that the welcome was processed. */
data object ClientReady : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.CLIENT_READY
}

/**
 * One client input frame.
 *
 * [sequence] mirrors the envelope sequence and is validated to be identical. [tick] is the tick
 * the commands target; the caller supplies it, this module never invents gameplay timing.
 */
@JsonPropertyOrder("tick", "sequence", "commands")
data class InputFrame @JsonCreator constructor(
    @JsonProperty("tick") val tick: Long,
    @JsonProperty("sequence") val sequence: Long,
    @JsonProperty("commands") val commands: List<NetCommand> = emptyList(),
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.INPUT_FRAME
}

/**
 * Host-authoritative state sample.
 *
 * [state] is an opaque string owned by the game layer. [checksum] is verified by the receiving
 * session against [NetChecksum.of] of [state]. A `null` state is hashed as an empty string.
 */
@JsonPropertyOrder("tick", "checksum", "state")
data class Snapshot @JsonCreator constructor(
    @JsonProperty("tick") val tick: Long,
    @JsonProperty("checksum") val checksum: String,
    @JsonProperty("state") val state: String? = null,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.SNAPSHOT
}

/** Acknowledgement of an accepted sequence number. */
@JsonPropertyOrder("sequence")
data class Ack @JsonCreator constructor(
    @JsonProperty("sequence") val sequence: Long,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.ACK
}

/** Graceful session termination. */
@JsonPropertyOrder("reason")
data class Disconnect @JsonCreator constructor(
    @JsonProperty("reason") val reason: String,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.DISCONNECT
}

/**
 * Liveness probe. [nonce] is opaque, echoed by [Pong] and never interpreted by the session.
 *
 * A [NetSession] answers every accepted [Ping] with a [Pong] automatically, so callers only need
 * to send pings and observe [NetEvent.PongReceived] (or any other inbound event) to know the peer
 * is alive. Heartbeat scheduling lives in `:net-mode`.
 */
@JsonPropertyOrder("nonce")
data class Ping @JsonCreator constructor(
    @JsonProperty("nonce") val nonce: Long = 0L,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.PING
}

/** Answer to [Ping]. [nonce] is copied from the probe. */
@JsonPropertyOrder("nonce")
data class Pong @JsonCreator constructor(
    @JsonProperty("nonce") val nonce: Long = 0L,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.PONG
}

/** Client-requested authoritative pocket/campaign event page (opt-in, no identity fields). */
@JsonPropertyOrder("requestId", "cursor", "limit", "scope")
data class PocketEventsRequest @JsonCreator constructor(
    @JsonProperty("requestId") val requestId: Long,
    @JsonProperty("cursor") val cursor: Long,
    @JsonProperty("limit") val limit: Int,
    @JsonProperty("scope") val scope: PocketEventsScope,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.POCKET_EVENTS_REQUEST
}

/** Engine-neutral wire record mapped from committed pocket journal entry. */
@JsonPropertyOrder("sequence", "hostTick", "sourcePocketId", "localTick", "eventId", "type", "payload", "scope")
data class PocketEventRecord @JsonCreator constructor(
    @JsonProperty("sequence") val sequence: Long,
    @JsonProperty("hostTick") val hostTick: Long,
    @JsonProperty("sourcePocketId") val sourcePocketId: String,
    @JsonProperty("localTick") val localTick: Long,
    @JsonProperty("eventId") val eventId: String,
    @JsonProperty("type") val type: String,
    @JsonProperty("payload") val payload: String = "",
    @JsonProperty("scope") val scope: String,
)

/** Bounded authoritative page response. pocketId/generation are set for CURRENT_POCKET scope. */
@JsonPropertyOrder("requestId", "cursor", "nextSequence", "gap", "denied", "oldestRetainedSequence", "pocketId", "pocketGeneration", "scope", "events")
data class PocketEventsPage @JsonCreator constructor(
    @JsonProperty("requestId") val requestId: Long,
    @JsonProperty("cursor") val cursor: Long,
    @JsonProperty("nextSequence") val nextSequence: Long,
    @JsonProperty("gap") val gap: Boolean,
    @JsonProperty("denied") val denied: Boolean = false,
    @JsonProperty("oldestRetainedSequence") val oldestRetainedSequence: Long? = null,
    @JsonProperty("pocketId") val pocketId: String? = null,
    @JsonProperty("pocketGeneration") val pocketGeneration: Long? = null,
    @JsonProperty("scope") val scope: PocketEventsScope,
    @JsonProperty("events") val events: List<PocketEventRecord> = emptyList(),
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.POCKET_EVENTS_PAGE
}

/** Result status for an application command (distinct from director effects). */
enum class ApplicationCommandStatus(val wireName: String) {
    ACCEPTED("ACCEPTED"),
    REJECTED("REJECTED"),
    UNAVAILABLE("UNAVAILABLE"),
    STALE_LOCATION("STALE_LOCATION"),
    ;
    companion object {
        fun fromWireName(name: String): ApplicationCommandStatus? = entries.firstOrNull { it.wireName == name }
    }
}

/**
 * Opt-in application command request (transport contract only; no gameplay execution in default host).
 *
 * Identity/authority come from the bound session; no actor/playerId/privilege/scope fields.
 * [pocketGeneration] is a client precondition (never authority).
 */
@JsonPropertyOrder("requestId", "commandId", "commandType", "pocketId", "pocketGeneration", "payload")
data class ApplicationCommandRequest @JsonCreator constructor(
    @JsonProperty("requestId") val requestId: Long,
    @JsonProperty("commandId") val commandId: String,
    @JsonProperty("commandType") val commandType: String,
    @JsonProperty("pocketId") val pocketId: String,
    @JsonProperty("pocketGeneration") val pocketGeneration: Long,
    @JsonProperty("payload") val payload: String,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.APPLICATION_COMMAND_REQUEST
    companion object {
        const val MAX_COMMAND_ID_CHARS: Int = 96
        const val MAX_COMMAND_TYPE_CHARS: Int = 64
        const val MAX_POCKET_ID_CHARS: Int = 256
        const val MAX_PAYLOAD_UTF8_BYTES: Int = 2048
        val COMMAND_ID_REGEX: Regex = Regex("^[A-Za-z0-9._:-]{1,$MAX_COMMAND_ID_CHARS}$")
        val COMMAND_TYPE_REGEX: Regex = Regex("^[a-z][a-z0-9._-]{0,63}$")
    }
}

/** Correlated application command result. No user payload echo on rejection/unavailable/stale. */
@JsonPropertyOrder("requestId", "commandId", "status", "outcomeCode", "committedHostTick", "payload")
data class ApplicationCommandResult @JsonCreator constructor(
    @JsonProperty("requestId") val requestId: Long,
    @JsonProperty("commandId") val commandId: String,
    @JsonProperty("status") val status: ApplicationCommandStatus,
    @JsonProperty("outcomeCode") val outcomeCode: String,
    @JsonProperty("committedHostTick") val committedHostTick: Long? = null,
    @JsonProperty("payload") val payload: String? = null,
) : NetPayload {
    override val type: NetPayloadType get() = NetPayloadType.APPLICATION_COMMAND_RESULT
    companion object {
        const val MAX_OUTCOME_CODE_CHARS: Int = 64
        const val MAX_PAYLOAD_UTF8_BYTES: Int = 2048
        val OUTCOME_CODE_REGEX: Regex = Regex("^[A-Za-z0-9._:-]{1,$MAX_OUTCOME_CODE_CHARS}$")
    }
}

/**
 * Generic, game-agnostic command.
 *
 * [payload] keys are sorted on write, so two maps with the same entries produce byte-identical
 * JSON regardless of insertion order. Values are strings to keep this foundation free of game
 * types; the game layer decides how to parse them.
 *
 * Director effects reuse this command with `type = "effect"` and add three additive, optional
 * fields: [effectId] (allowlisted effect name), [commandId] (idempotency key) and [params] (typed
 * parameters). All three are absent from the canonical JSON of a non-effect command, so the old
 * wire form is byte-identical. The protocol only validates their shape; whether the effect is
 * known, permitted and within budget is decided by the server-side control layer.
 */
@JsonPropertyOrder("type", "effectId", "commandId", "params", "payload")
data class NetCommand @JsonCreator constructor(
    @JsonProperty("type") val type: String,
    @JsonProperty("payload") val payload: Map<String, String> = emptyMap(),
    @JsonProperty("effectId") val effectId: String? = null,
    @JsonProperty("commandId") val commandId: String? = null,
    @JsonProperty("params") val params: Map<String, String>? = null,
) {
    /** True for a director-effect command; the server still decides whether to honour it. */
    @get:JsonIgnore
    val isEffect: Boolean get() = type == EFFECT_TYPE

    companion object {
        /** Wire name of a director-effect command. */
        const val EFFECT_TYPE: String = "effect"

        /** Maximum accepted length of [effectId] and [commandId]. */
        const val MAX_ID_CHARS: Int = 64
    }
}
