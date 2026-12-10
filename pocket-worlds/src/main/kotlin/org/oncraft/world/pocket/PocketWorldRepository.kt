package org.oncraft.world.pocket

import java.nio.file.Path
import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.EcsSnapshotErrorCode
import org.oncraft.ecs.save.EcsSnapshotException
import org.oncraft.ecs.save.EcsSnapshotFormat
import org.oncraft.ecs.save.EcsSnapshotJson
import org.oncraft.world.db.CellRecord
import org.oncraft.world.db.CommandRecord
import org.oncraft.world.db.PocketWorldMeta as StoredPocketWorldMeta
import org.oncraft.world.db.WorldDatabase
import org.oncraft.world.db.WorldSnapshotRecord

/**
 * End-to-end repository for one SQLite pocket world.
 *
 * The repository binds a [WorldDatabase] to an [EcsSnapshotCodec]. It owns no simulation state and
 * never reads a clock: callers supply ticks, seeds, cell payloads and command payloads. Every write
 * either is a single scoped database call or uses the database's explicit transaction helpers.
 *
 * ### Snapshot contract
 *
 * - [saveSnapshot] serializes an [EcsWorld] through the codec registry and stores the canonical
 *   versioned JSON at `(worldId, tick)`.
 * - [loadSnapshot] validates `(worldId, format)` and restores an exact world: entity indices,
 *   generations, free slots, empty entities and component values.
 * - Re-saving the same tick replaces that snapshot atomically. Snapshots at different ticks
 *   coexist and are listed in ascending tick order.
 * - A world component without a codec is rejected before anything is written; an unknown stored
 *   component is rejected on load. Both surface as [PocketWorldErrorCode.MISSING_CODEC].
 *
 * ### Ordering
 *
 * - worlds by id;
 * - snapshots by tick;
 * - cells by `(cellX, cellZ, lod)`;
 * - commands by `(tick, sequence)`.
 *
 * ### Limits
 *
 * Single writer, one connection, no encryption/compression, no cross-database transaction. This is
 * a persistence edge, not a replacement for `GameSave` v1, replay autosave or the simulation.
 */
class PocketWorldRepository(
    private val database: WorldDatabase,
    private val snapshots: EcsSnapshotCodec,
) {

    /** Path of the underlying database, or `null` for an in-memory database. */
    val path: Path? get() = database.path

    // ---------------------------------------------------------------------------------------------
    // Worlds
    // ---------------------------------------------------------------------------------------------

    /** Inserts a new world. A duplicate id fails with `WorldDbErrorCode.DUPLICATE`. */
    fun create(meta: PocketWorldMeta) {
        database.createWorld(meta.toStored())
    }

    /**
     * Creates a world and its first snapshot in one database transaction.
     *
     * The snapshot is encoded before the transaction starts, so a missing codec leaves the database
     * untouched. A duplicate world id, an invalid tick or any SQL failure rolls back both rows.
     */
    fun createWithSnapshot(meta: PocketWorldMeta, tick: Long, world: EcsWorld): PocketWorldSnapshotRef {
        requireTickAtOrAfterCreation(meta, tick)
        val payload = encodeSnapshot(world)
        val record = WorldSnapshotRecord(
            worldId = meta.id.value,
            tick = tick,
            format = EcsSnapshotFormat.FORMAT,
            payload = payload,
        )
        database.createWorldWithSnapshot(meta.toStored(), record)
        return record.toRef()
    }

    /** Returns the world metadata, or `null` when it does not exist. */
    fun world(id: PocketWorldId): PocketWorldMeta? = database.getWorld(id.value)?.toPocket()

    /** All worlds, ordered by id. */
    fun listWorlds(): List<PocketWorldMeta> = database.listWorlds().map { it.toPocket() }

    /** Deletes a world and cascades to snapshots, cells, entities and commands. */
    fun deleteWorld(id: PocketWorldId): Boolean = database.deleteWorld(id.value)

    // ---------------------------------------------------------------------------------------------
    // Snapshots
    // ---------------------------------------------------------------------------------------------

    /**
     * Serializes [world] and stores or replaces the snapshot at [tick].
     *
     * @throws PocketWorldException [PocketWorldErrorCode.WORLD_NOT_FOUND] for a missing world.
     * @throws PocketWorldException [PocketWorldErrorCode.INVALID] for a tick before `createdTick`.
     * @throws PocketWorldException [PocketWorldErrorCode.MISSING_CODEC] when a component has no
     *   registered codec.
     */
    fun saveSnapshot(worldId: PocketWorldId, tick: Long, world: EcsWorld): PocketWorldSnapshotRef {
        val meta = requireWorld(worldId)
        requireTickAtOrAfterCreation(meta, tick)
        val payload = encodeSnapshot(world)
        val record = WorldSnapshotRecord(
            worldId = worldId.value,
            tick = tick,
            format = EcsSnapshotFormat.FORMAT,
            payload = payload,
        )
        database.putSnapshot(record)
        return record.toRef()
    }

    /**
     * Loads the snapshot at the exact tick and restores a fresh [EcsWorld].
     *
     * @throws PocketWorldException [PocketWorldErrorCode.WORLD_NOT_FOUND] / `SNAPSHOT_NOT_FOUND`.
     * @throws PocketWorldException [PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH] for an unknown
     *   stored format or snapshot version.
     * @throws PocketWorldException [PocketWorldErrorCode.MISSING_CODEC] for an unknown component.
     * @throws PocketWorldException [PocketWorldErrorCode.INVALID_SNAPSHOT] for a malformed payload.
     */
    fun loadSnapshot(worldId: PocketWorldId, tick: Long): EcsWorld {
        requireWorld(worldId)
        val record = database.getSnapshot(worldId.value, tick)
            ?: throw PocketWorldException(
                PocketWorldErrorCode.SNAPSHOT_NOT_FOUND,
                "World '${worldId.value}' has no snapshot at tick $tick",
            )
        return decodeSnapshot(worldId, record)
    }

    /** The highest-tick snapshot reference, or `null` when the world has no snapshots. */
    fun latestSnapshot(worldId: PocketWorldId): PocketWorldSnapshotRef? {
        requireWorld(worldId)
        return database.latestSnapshot(worldId.value)?.toRef()
    }

    /**
     * Loads [ref] only when it belongs to [worldId].
     *
     * This is the explicit mismatch guard for callers that pass a reference obtained elsewhere.
     * A foreign reference fails with [PocketWorldErrorCode.SNAPSHOT_WORLD_MISMATCH] before any
     * database read.
     */
    fun loadSnapshot(worldId: PocketWorldId, ref: PocketWorldSnapshotRef): EcsWorld {
        if (ref.worldId != worldId) {
            throw PocketWorldException(
                PocketWorldErrorCode.SNAPSHOT_WORLD_MISMATCH,
                "Snapshot belongs to world '${ref.worldId.value}', not '${worldId.value}'",
            )
        }
        return loadSnapshot(worldId, ref.tick)
    }

    /** All snapshot references, ordered by tick ascending. */
    fun listSnapshots(worldId: PocketWorldId): List<PocketWorldSnapshotRef> {
        requireWorld(worldId)
        return database.listSnapshots(worldId.value).map { it.toRef() }
    }

    // ---------------------------------------------------------------------------------------------
    // Streamed cells
    // ---------------------------------------------------------------------------------------------

    /** Inserts or replaces one cell payload keyed by `(worldId, cellX, cellZ, lod)`. */
    fun putCell(
        worldId: PocketWorldId,
        cellX: Long,
        cellZ: Long,
        lod: Int,
        payload: ByteArray,
        updatedTick: Long,
    ) {
        database.putCell(
            CellRecord(
                worldId = worldId.value,
                cellX = cellX,
                cellZ = cellZ,
                lod = lod,
                payload = payload,
                updatedTick = updatedTick,
            ),
        )
    }

    /** Returns one exact cell, or `null`. */
    fun getCell(worldId: PocketWorldId, cellX: Long, cellZ: Long, lod: Int): CellRecord? =
        database.getCell(worldId.value, cellX, cellZ, lod)

    /** All cells of the world, ordered by `(cellX, cellZ, lod)`. */
    fun listCells(worldId: PocketWorldId): List<CellRecord> {
        requireWorld(worldId)
        return database.listCells(worldId.value)
    }

    // ---------------------------------------------------------------------------------------------
    // Deterministic command journal
    // ---------------------------------------------------------------------------------------------

    /** Appends one caller-numbered command. A duplicate `(tick, sequence)` is rejected. */
    fun appendCommand(
        worldId: PocketWorldId,
        tick: Long,
        sequence: Long,
        payload: ByteArray,
    ) {
        database.appendCommand(
            CommandRecord(
                worldId = worldId.value,
                tick = tick,
                sequence = sequence,
                payload = payload,
            ),
        )
    }

    /** All commands of the world, ordered by `(tick, sequence)`. */
    fun listCommands(worldId: PocketWorldId): List<CommandRecord> {
        requireWorld(worldId)
        return database.listCommands(worldId.value)
    }

    // ---------------------------------------------------------------------------------------------
    // Diagnostics
    // ---------------------------------------------------------------------------------------------

    /** Stable logical summary: snapshot ticks, cell count and command count. */
    fun info(worldId: PocketWorldId): PocketWorldInfo {
        val meta = requireWorld(worldId)
        return PocketWorldInfo(
            id = meta.id,
            name = meta.name,
            seed = meta.seed,
            createdTick = meta.createdTick,
            snapshotTicks = database.listSnapshots(worldId.value).map { it.tick },
            cellCount = database.listCells(worldId.value).size,
            commandCount = database.listCommands(worldId.value).size,
        )
    }

    /** Deterministic logical SHA-256 checksums; never hashes SQLite file bytes. */
    fun checksums(worldId: PocketWorldId): PocketWorldChecksums {
        val meta = requireWorld(worldId)
        return PocketWorldChecksums.compute(
            meta = meta,
            snapshots = database.listSnapshots(worldId.value),
            cells = database.listCells(worldId.value),
            commands = database.listCommands(worldId.value),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Mapping and validation
    // ---------------------------------------------------------------------------------------------

    private fun requireWorld(id: PocketWorldId): PocketWorldMeta =
        world(id) ?: throw PocketWorldException(
            PocketWorldErrorCode.WORLD_NOT_FOUND,
            "Pocket world '${id.value}' not found",
        )

    private fun requireTickAtOrAfterCreation(meta: PocketWorldMeta, tick: Long) {
        if (tick < 0) {
            throw PocketWorldException(
                PocketWorldErrorCode.INVALID,
                "Snapshot tick must be non-negative: $tick",
            )
        }
        if (tick < meta.createdTick) {
            throw PocketWorldException(
                PocketWorldErrorCode.INVALID,
                "Snapshot tick $tick is before world creation tick ${meta.createdTick}",
            )
        }
    }

    private fun encodeSnapshot(world: EcsWorld): String = try {
        snapshots.saveToString(world)
    } catch (error: EcsSnapshotException) {
        val code = when (error.code) {
            EcsSnapshotErrorCode.MISSING_CODEC -> PocketWorldErrorCode.MISSING_CODEC
            EcsSnapshotErrorCode.INVALID_FORMAT,
            EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
            -> PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH
            else -> PocketWorldErrorCode.INVALID_SNAPSHOT
        }
        throw PocketWorldException(code, "Cannot encode ECS snapshot: ${error.message}", error)
    }

    private fun decodeSnapshot(worldId: PocketWorldId, record: WorldSnapshotRecord): EcsWorld {
        if (record.worldId != worldId.value) {
            throw PocketWorldException(
                PocketWorldErrorCode.SNAPSHOT_WORLD_MISMATCH,
                "Snapshot belongs to world '${record.worldId}', not '${worldId.value}'",
            )
        }
        if (record.format != EcsSnapshotFormat.FORMAT) {
            throw PocketWorldException(
                PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH,
                "Unsupported snapshot format '${record.format}' " +
                    "(expected '${EcsSnapshotFormat.FORMAT}')",
            )
        }
        return try {
            snapshots.load(record.payload)
        } catch (error: EcsSnapshotException) {
            val code = when (error.code) {
                EcsSnapshotErrorCode.MISSING_CODEC,
                EcsSnapshotErrorCode.UNKNOWN_COMPONENT,
                -> PocketWorldErrorCode.MISSING_CODEC
                EcsSnapshotErrorCode.INVALID_FORMAT,
                EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
                -> PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH
                else -> PocketWorldErrorCode.INVALID_SNAPSHOT
            }
            throw PocketWorldException(
                code,
                "Cannot decode snapshot at tick ${record.tick}: ${error.message}",
                error,
            )
        }
    }

    private fun PocketWorldMeta.toStored(): StoredPocketWorldMeta = StoredPocketWorldMeta(
        id = id.value,
        name = name,
        seed = seed,
        createdTick = createdTick,
        metadataJson = encodeMetadata(metadata),
    )

    private fun StoredPocketWorldMeta.toPocket(): PocketWorldMeta = PocketWorldMeta(
        id = PocketWorldId(id),
        name = name,
        seed = seed,
        createdTick = createdTick,
        metadata = decodeMetadata(metadataJson),
    )

    private fun WorldSnapshotRecord.toRef(): PocketWorldSnapshotRef = PocketWorldSnapshotRef(
        worldId = PocketWorldId(worldId),
        tick = tick,
        format = format,
        payload = payload,
    )

    private fun encodeMetadata(metadata: Map<String, String>): String = try {
        EcsSnapshotJson.mapper.writeValueAsString(metadata.toSortedMap())
    } catch (error: Exception) {
        throw PocketWorldException(
            PocketWorldErrorCode.INVALID,
            "Cannot encode pocket-world metadata: ${error.message}",
            error,
        )
    }

    private fun decodeMetadata(json: String): Map<String, String> {
        val node = try {
            EcsSnapshotJson.mapper.readTree(json)
        } catch (error: Exception) {
            throw PocketWorldException(
                PocketWorldErrorCode.INVALID,
                "Stored pocket-world metadata is not valid JSON: ${error.message}",
                error,
            )
        }
        if (node == null || !node.isObject) {
            throw PocketWorldException(
                PocketWorldErrorCode.INVALID,
                "Stored pocket-world metadata must be a JSON object",
            )
        }
        val result = LinkedHashMap<String, String>()
        for (entry in node.properties()) {
            if (!entry.value.isTextual) {
                throw PocketWorldException(
                    PocketWorldErrorCode.INVALID,
                    "Stored metadata value '${entry.key}' must be a string",
                )
            }
            result[entry.key] = entry.value.textValue()
        }
        return result.toSortedMap()
    }
}
