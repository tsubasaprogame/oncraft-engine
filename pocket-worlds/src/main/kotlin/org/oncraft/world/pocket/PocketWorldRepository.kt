package org.oncraft.world.pocket

import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.world.db.WorldDatabase

/**
 * ECS-specialized pocket-world repository.
 *
 * Keeps the original constructor and API for existing ECS callers (demo, template store) while the
 * generic persistence implementation lives in [TypedPocketWorldRepository].
 */
class PocketWorldRepository(
    database: WorldDatabase,
    snapshots: EcsSnapshotCodec,
) : TypedPocketWorldRepository<EcsWorld>(database, EcsPocketSnapshotCodec(snapshots))
