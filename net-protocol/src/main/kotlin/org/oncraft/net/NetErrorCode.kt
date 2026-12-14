package org.oncraft.net

/**
 * Stable, machine-readable failure codes returned by the protocol reader and session logic.
 *
 * The enum names are part of the public contract; callers may log or switch on them. Messages are
 * diagnostic and must not be parsed.
 */
enum class NetErrorCode {
    /** The input is not valid JSON or is not a JSON object. */
    INVALID_JSON,

    /** A required envelope or payload field is absent. */
    MISSING_FIELD,

    /** A field has the wrong JSON type, is blank, or is otherwise structurally invalid. */
    INVALID_FIELD,

    /** The envelope schema version is not [NetProtocol.CURRENT_VERSION]. */
    UNSUPPORTED_VERSION,

    /** The envelope `type` is not a known payload type. */
    UNKNOWN_MESSAGE_TYPE,

    /** A sequence number is negative, non-integral, out of range, or inconsistent with its frame. */
    INVALID_SEQUENCE,

    /** A tick value is negative, non-integral, or out of range. */
    INVALID_TICK,

    /** The received sequence was already accepted. */
    DUPLICATE_SEQUENCE,

    /** The received sequence is before the next expected sequence (a gap or a stale replay). */
    OUT_OF_ORDER_SEQUENCE,

    /** The client and server protocol versions differ during the handshake. */
    PROTOCOL_VERSION_MISMATCH,

    /** The snapshot checksum does not match the checksum of its state. */
    CHECKSUM_MISMATCH,

    /** A message arrived before the handshake completed. */
    HANDSHAKE_REQUIRED,

    /** A message type is not valid in the current role or state. */
    UNEXPECTED_MESSAGE,

    /** The envelope session id does not match the session. */
    SESSION_MISMATCH,

    /** The session has been closed or disconnected. */
    DISCONNECTED,

    /** Increasing a sequence counter would overflow a signed 64-bit value. */
    SEQUENCE_OVERFLOW,

    /** Increasing the tick counter would overflow a signed 64-bit value. */
    TICK_OVERFLOW,

    /** The underlying transport is closed. */
    TRANSPORT_CLOSED,

    /** A framed payload exceeds the configured maximum frame size. */
    FRAME_TOO_LARGE,

    /** A frame header or payload ended before the declared length. */
    FRAME_TRUNCATED,

    /** A socket or writer-queue operation failed. */
    TRANSPORT_IO,

    /** The peer did not present an authentication token while the host requires one. */
    AUTH_REQUIRED,

    /** The peer presented an authentication token that does not match the host's token. */
    AUTH_FAILED,

    /** TLS configuration, keystore or truststore is missing or invalid. */
    TLS_CONFIGURATION,

    /** The peer exceeded the host's inbound frame rate limit. */
    RATE_LIMITED,

    /** A heartbeat timed out: no frame arrived within the configured liveness window. */
    HEARTBEAT_TIMEOUT,

    /** A spectator connection sent input; observers are read-only. */
    SPECTATOR_READ_ONLY,
}

/**
 * Failure raised by the protocol reader or session logic.
 *
 * This type intentionally does not extend the sealed `OnCraftError` hierarchy: that hierarchy is
 * closed to its own package. It still flows through [org.oncraft.core.errors.Result.Failure], so
 * callers handle it like every other engine error.
 */
class NetProtocolException(
    val code: NetErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name
}
