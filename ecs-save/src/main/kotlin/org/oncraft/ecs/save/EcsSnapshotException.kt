package org.oncraft.ecs.save

/**
 * Stable, machine-readable failure classification for ECS snapshots.
 *
 * The enum names are part of the public contract; callers may branch on
 * [EcsSnapshotException.code]. Diagnostic messages must not be parsed.
 */
enum class EcsSnapshotErrorCode {
    /** The input is empty, is not JSON, or is not a JSON object. */
    INVALID_JSON,

    /** The root `format` field is not [EcsSnapshotFormat.FORMAT]. */
    INVALID_FORMAT,

    /** The snapshot `version` is missing, malformed, or not [EcsSnapshotFormat.CURRENT_VERSION]. */
    UNSUPPORTED_VERSION,

    /** A field has the wrong JSON type, a blank name, or another structural defect. */
    INVALID_FIELD,

    /** Two entity records address the same slot, or an entity slot appears twice. */
    DUPLICATE_ENTITY,

    /** A component key or one entity entry under a key appears twice. */
    DUPLICATE_COMPONENT,

    /** An ordered array is not in its canonical ascending order. */
    OUT_OF_ORDER,

    /** An entity record or component reference is internally inconsistent. */
    INVALID_ENTITY,

    /** A snapshot component key has no registered codec while the policy is FAIL. */
    UNKNOWN_COMPONENT,

    /** A world component key has no registered codec while saving. */
    MISSING_CODEC,

    /** A component codec threw or returned a value of the wrong runtime type. */
    CODEC_FAILED,
}

/**
 * Failure raised while writing or reading an ECS snapshot.
 *
 * Messages are deterministic and mention the stable [code] plus the offending
 * array index, entity or component key. Call [stableCode] for logs.
 */
class EcsSnapshotException(
    val code: EcsSnapshotErrorCode,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name

    override fun toString(): String = "EcsSnapshotException($code): ${message.orEmpty()}"
}
