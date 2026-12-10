package org.oncraft.runtime.mode

/**
 * Stable classification of a [ModeException].
 *
 * Codes are part of the public contract: hosts and tests branch on them instead
 * of parsing messages. Messages stay deterministic and mention the offending
 * mode or value.
 */
enum class ModeErrorCode {
    /** A [RuntimeModeId] is blank or contains surrounding whitespace. */
    INVALID_MODE_ID,

    /** A [RuntimeModeConfig] field or a runtime operation argument is invalid. */
    INVALID_CONFIG,

    /** The same [RuntimeModeId] was registered twice in one [ModeHost]. */
    DUPLICATE_MODE,

    /** The requested mode is not registered in the host. */
    UNKNOWN_MODE,

    /** A mode would exceed its configured subscription limit. */
    SUBSCRIPTION_LIMIT,

    /** Host ticks must be non-decreasing. */
    INVALID_TICK,

    /** An operation was attempted on a closed [ModeRuntime] or [ModeEventScope]. */
    MODE_CLOSED,

    /** A mode-scoped event was published while the mode was not active. */
    MODE_INACTIVE,
}

/** Failure raised by the runtime-mode layer. */
class ModeException(
    val code: ModeErrorCode,
    message: String,
) : RuntimeException(message) {
    override fun toString(): String = "ModeException($code): ${message.orEmpty()}"
}
