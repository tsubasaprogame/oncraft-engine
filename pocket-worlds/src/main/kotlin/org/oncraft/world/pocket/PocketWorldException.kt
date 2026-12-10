package org.oncraft.world.pocket

/**
 * Stable, machine-readable failure classification for pocket-world persistence.
 *
 * Database-level failures keep using `org.oncraft.world.db.WorldDbException`; this enum covers the
 * repository boundary: missing worlds/snapshots, mismatch checks and codec failures. Branch on
 * [PocketWorldException.code], never on message text.
 */
enum class PocketWorldErrorCode {
    /** The requested world does not exist. */
    WORLD_NOT_FOUND,

    /** The world exists but has no snapshot at the requested tick. */
    SNAPSHOT_NOT_FOUND,

    /** Caller input is inconsistent, for example a snapshot tick before world creation. */
    INVALID,

    /** A snapshot record names a different world than the operation was scoped to. */
    SNAPSHOT_WORLD_MISMATCH,

    /** The stored snapshot format is not the supported `oncraft.ecs` contract. */
    SNAPSHOT_FORMAT_MISMATCH,

    /** A component has no registered codec, so the snapshot cannot be saved or loaded exactly. */
    MISSING_CODEC,

    /** The payload is malformed or violates the ECS snapshot document contract. */
    INVALID_SNAPSHOT,
}

/** Repository-level pocket-world failure carrying a stable [code]. */
class PocketWorldException(
    val code: PocketWorldErrorCode,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {

    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name

    override fun toString(): String = "PocketWorldException($code): ${message.orEmpty()}"
}
