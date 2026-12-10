package org.oncraft.behavior

/**
 * Stable classification of a [BehaviorException].
 *
 * Codes are part of the public contract: hosts and tests branch on them instead of parsing
 * localized message text.
 */
enum class BehaviorErrorCode {
    /** A node definition is malformed: blank id, empty composite, negative/zero count, bad threshold. */
    INVALID_NODE,

    /** A blackboard key or operation is malformed. */
    INVALID_BLACKBOARD,

    /** `require` was called for a key that has no value. */
    MISSING_BLACKBOARD_VALUE,

    /** A stored value does not match the runtime type of its key. */
    INVALID_BLACKBOARD_TYPE,
}

/**
 * Failure raised by the behavior-tree foundation.
 *
 * Messages are deterministic and mention the stable error [code] and the offending node or key.
 */
class BehaviorException(
    val code: BehaviorErrorCode,
    message: String,
) : RuntimeException(message) {
    override fun toString(): String = "BehaviorException($code): ${message.orEmpty()}"
}
