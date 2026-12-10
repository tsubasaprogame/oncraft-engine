package org.oncraft.world.db

/**
 * Stable error codes for [WorldDatabase].
 *
 * Callers should branch on [WorldDbException.code], never on the message text.
 */
enum class WorldDbErrorCode {
    /** The database file/connection could not be opened, configured or validated. */
    OPEN,

    /** The schema version is incompatible or a migration failed. */
    MIGRATION,

    /** A primary/unique key already exists (for example a duplicate world or command). */
    DUPLICATE,

    /** A referenced world/row does not exist. */
    NOT_FOUND,

    /** Caller-supplied input failed validation. */
    INVALID,

    /** Any other SQLite/JDBC failure. */
    SQL,
}

/**
 * Exception thrown by the world persistence layer.
 *
 * [code] is part of the public contract; the message is diagnostic and may change.
 */
class WorldDbException(
    val code: WorldDbErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
