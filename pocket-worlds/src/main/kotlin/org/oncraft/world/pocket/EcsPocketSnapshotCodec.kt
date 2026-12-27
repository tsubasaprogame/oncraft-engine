package org.oncraft.world.pocket

import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.EcsSnapshotErrorCode
import org.oncraft.ecs.save.EcsSnapshotException
import org.oncraft.ecs.save.EcsSnapshotFormat

/** Adapts the ECS snapshot codec to the generic pocket-world snapshot seam. */
class EcsPocketSnapshotCodec(
    private val delegate: EcsSnapshotCodec,
) : PocketSnapshotCodec<EcsWorld> {
    override val format: String = EcsSnapshotFormat.FORMAT

    override fun encode(value: EcsWorld): String = try {
        delegate.saveToString(value)
    } catch (error: EcsSnapshotException) {
        throw PocketWorldException(
            encodeCode(error.code),
            "Cannot encode ECS snapshot: ${error.message}",
            error,
        )
    }

    override fun decode(payload: String): EcsWorld = try {
        delegate.load(payload)
    } catch (error: EcsSnapshotException) {
        throw PocketWorldException(
            decodeCode(error.code),
            error.message ?: "Cannot decode ECS snapshot",
            error,
        )
    }

    private fun encodeCode(code: EcsSnapshotErrorCode): PocketWorldErrorCode = when (code) {
        EcsSnapshotErrorCode.MISSING_CODEC -> PocketWorldErrorCode.MISSING_CODEC
        EcsSnapshotErrorCode.INVALID_FORMAT,
        EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
        -> PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH
        else -> PocketWorldErrorCode.INVALID_SNAPSHOT
    }

    private fun decodeCode(code: EcsSnapshotErrorCode): PocketWorldErrorCode = when (code) {
        EcsSnapshotErrorCode.MISSING_CODEC,
        EcsSnapshotErrorCode.UNKNOWN_COMPONENT,
        -> PocketWorldErrorCode.MISSING_CODEC
        EcsSnapshotErrorCode.INVALID_FORMAT,
        EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
        -> PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH
        else -> PocketWorldErrorCode.INVALID_SNAPSHOT
    }
}
