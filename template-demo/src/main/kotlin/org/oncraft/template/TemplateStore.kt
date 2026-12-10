package org.oncraft.template

import org.oncraft.ecs.EcsWorld
import org.oncraft.world.db.WorldDatabase
import org.oncraft.world.pocket.PocketWorldId
import org.oncraft.world.pocket.PocketWorldInfo
import org.oncraft.world.pocket.PocketWorldMeta
import org.oncraft.world.pocket.PocketWorldRepository
import org.oncraft.world.pocket.PocketWorldSnapshotRef
import java.nio.file.Files
import java.nio.file.Path

/**
 * SQLite pocket-world edge for the template.
 *
 * The store owns one [WorldDatabase] and a [PocketWorldRepository] over the template codecs. It
 * never advances the simulation: callers pass the tick and the current [EcsWorld]. Snapshots are
 * stored at `(worldId, tick)` and the latest snapshot is restored exactly, including free slots
 * and entity generations.
 */
class TemplateStore private constructor(
    private val database: WorldDatabase,
    private val repository: PocketWorldRepository,
) : AutoCloseable {

    val path: Path?
        get() = repository.path

    /** Deletes only this template world, if it exists. */
    fun reset() {
        if (repository.world(WORLD_ID) != null) {
            repository.deleteWorld(WORLD_ID)
        }
    }

    /** Deletes the old template world and writes the initial snapshot at [tick]. */
    fun resetAndCreate(
        world: EcsWorld,
        seed: Long,
        tick: Long = 0L,
    ): PocketWorldSnapshotRef {
        reset()
        val meta = PocketWorldMeta(
            id = WORLD_ID,
            name = "OnCraft template demo",
            seed = seed,
            createdTick = tick,
            metadata = mapOf(
                "generator" to "template-demo",
                "schema" to "1",
            ),
        )
        return repository.createWithSnapshot(meta, tick, world)
    }

    /** Stores or replaces the snapshot at [tick]. */
    fun save(tick: Long, world: EcsWorld): PocketWorldSnapshotRef =
        repository.saveSnapshot(WORLD_ID, tick, world)

    /** The highest-tick snapshot, or `null` when the template world has not been created. */
    fun latestSnapshot(): PocketWorldSnapshotRef? {
        if (repository.world(WORLD_ID) == null) return null
        return repository.latestSnapshot(WORLD_ID)
    }

    /** Loads the highest-tick snapshot and restores a fresh [EcsWorld]. */
    fun loadLatest(): LoadedSnapshot? {
        val latest = latestSnapshot() ?: return null
        return LoadedSnapshot(
            ref = latest,
            world = repository.loadSnapshot(WORLD_ID, latest),
        )
    }

    /** Logical summary: snapshot ticks, cell and command counts. */
    fun info(): PocketWorldInfo = repository.info(WORLD_ID)

    override fun close() {
        database.close()
    }

    data class LoadedSnapshot(
        val ref: PocketWorldSnapshotRef,
        val world: EcsWorld,
    ) {
        val tick: Long get() = ref.tick
    }

    companion object {
        val WORLD_ID: PocketWorldId = PocketWorldId("template")

        /** Opens or creates the SQLite file, creating its parent directory when needed. */
        fun open(path: Path): TemplateStore {
            val absolute = path.toAbsolutePath().normalize()
            absolute.parent?.let { Files.createDirectories(it) }
            val database = WorldDatabase.open(absolute)
            return try {
                val repository = PocketWorldRepository(database, TemplateWorld.codec())
                TemplateStore(database, repository)
            } catch (error: Exception) {
                database.close()
                throw error
            }
        }
    }
}
