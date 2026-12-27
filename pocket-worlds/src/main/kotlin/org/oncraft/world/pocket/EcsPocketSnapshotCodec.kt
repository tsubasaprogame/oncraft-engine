package org.oncraft.world.pocket

import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.EcsSnapshotException
import org.oncraft.ecs.save.EcsSnapshotFormat

/** Adapts the ECS snapshot codec to the generic pocket-world snapshot seam. */
class EcsPocketSnapshotCodec(
    private val delegate: EcsSnapshotCodec,
) : PocketSnapshotCodec<EcsWorld> {
    override val format: String = EcsSnapshotFormat.FORMAT

    override fun encode(value: EcsWorld): String = delegate.saveToString(value)

    override fun decode(payload: String): EcsWorld = delegate.load(payload)

    internal fun snapshotException(error: EcsSnapshotException): EcsSnapshotException = error
}
