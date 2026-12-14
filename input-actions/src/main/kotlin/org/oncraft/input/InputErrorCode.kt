package org.oncraft.input

/**
 * Stable, machine-readable failure codes for the input action layer.
 *
 * Enum names are part of the public contract; callers may log or switch on them. Human-readable
 * exception messages are diagnostic and must not be parsed.
 */
enum class InputErrorCode {
    /** An [ActionId] is blank or malformed. */
    INVALID_ACTION,

    /** A context id is blank or malformed. */
    INVALID_CONTEXT,

    /** An action with the same id was already added to the builder. */
    DUPLICATE_ACTION,

    /** A context with the same id was already added to the builder. */
    DUPLICATE_CONTEXT,

    /** A binding, buffer or state query names an action that is not in the map. */
    UNKNOWN_ACTION,

    /** A binding or context command names a context that is not in the map. */
    UNKNOWN_CONTEXT,

    /** A binding or chord is structurally invalid (bad scale, dead zone, chord controls). */
    INVALID_BINDING,

    /** The exact same binding or chord is registered twice in one context. */
    DUPLICATE_BINDING,

    /** A chord is invalid or repeats an already registered chord. */
    INVALID_CHORD,

    /** A frame signal is invalid for its control, or an axis value is not finite. */
    INVALID_SIGNAL,

    /** The same control is supplied more than once in one [InputFrame]. */
    DUPLICATE_SIGNAL,

    /** A buffer request has a non-positive tick count. */
    INVALID_BUFFER,

    /** A JSON map/profile is malformed, has unknown fields or fails stable-format validation. */
    INVALID_CONFIG,

    /** A JSON map/profile declares a format version this build does not understand. */
    UNSUPPORTED_VERSION,

    /** A JSON binding names an unknown device such as `touch` or `midi`. */
    UNSUPPORTED_DEVICE,

    /** A profile merge or rebinding would create a binding conflict that the resolver rejected. */
    CONFLICT,

    /** A fixed binding cannot be reassigned or removed; it ignores user overrides. */
    FIXED_BINDING,
}

/**
 * Failure raised while constructing or driving the input action layer.
 *
 * It extends [IllegalArgumentException] so callers that already validate builder input with
 * `assertFailsWith<IllegalArgumentException>` continue to work, while still exposing a stable
 * [code]. It is not part of the closed `OnCraftError` hierarchy, matching other small foundation
 * modules such as `:ai-core`.
 */
class InputException(
    val code: InputErrorCode,
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name
}

internal fun inputFailure(
    code: InputErrorCode,
    message: String,
    cause: Throwable? = null,
): Nothing = throw InputException(code, message, cause)
