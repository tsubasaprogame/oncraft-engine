package org.oncraft.ecs

/**
 * Stable classification of an [EcsException].
 *
 * Codes are part of the public contract: tests and hosts may branch on them
 * instead of parsing localized messages.
 */
enum class EcsErrorCode {
    /** The handle is not alive: destroyed, stale or never created. */
    DEAD_ENTITY,

    /** The entity is alive but has no component for the requested key. */
    MISSING_COMPONENT,

    /** A component does not match the runtime type of its key. */
    INVALID_COMPONENT,

    /** A query or component key was malformed. */
    INVALID_QUERY,

    /** A system id or system registration is malformed. */
    INVALID_SYSTEM,

    /** A system id is already registered in the same schedule. */
    DUPLICATE_SYSTEM,

    /** A command buffer was used with the wrong world or in an invalid state. */
    INVALID_COMMAND,

    /** An entity handle or reservation is internally inconsistent. */
    INVALID_ENTITY,
}

/**
 * Failure raised by the ECS foundation.
 *
 * Messages are deterministic and mention the stable error [code] and the
 * offending entity or key. Callers should branch on [code], not on message
 * text.
 */
class EcsException(
    val code: EcsErrorCode,
    message: String,
) : RuntimeException(message) {
    override fun toString(): String = "EcsException($code): ${message.orEmpty()}"
}
