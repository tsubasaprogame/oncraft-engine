package org.oncraft.world.pocket

import java.nio.file.Path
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
 * End-to-end repository for one SQLite pocket world with a caller-provided snapshot codec.
 *
 * The repository owns no simulation state and never reads a clock: callers supply ticks, seeds,
 * cell payloads and command payloads. Snapshot payloads are opaque to the database and typed only
 * by [snapshots].
 */
open class TypedPocketWorldRepository<T : Any>(
    private val database: WorldDatabase,
    private val snapshots: PocketSnapshotCodec<T>,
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
     * The snapshot is encoded before the transaction starts, so a codec failure leaves the database
     * untouched. A duplicate world id, an invalid tick or any SQL failure rolls back both rows.
     */
    fun createWithSnapshot(meta: PocketWorldMeta, tick: Long, world: T): PocketWorldSnapshotRef {
        requireTickAtOrAfterCreation(meta, tick)
        val payload = encodeSnapshot(world)
        val record = WorldSnapshotRecord(
            worldId = meta.id.value,
            tick = tick,
            format = snapshots.format,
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
     */
    fun saveSnapshot(worldId: PocketWorldId, tick: Long, world: T): PocketWorldSnapshotRef {
        val meta = requireWorld(worldId)
        requireTickAtOrAfterCreation(meta, tick)
        val payload = encodeSnapshot(world)
        val record = WorldSnapshotRecord(
            worldId = worldId.value,
            tick = tick,
            format = snapshots.format,
            payload = payload,
        )
        database.putSnapshot(record)
        return record.toRef()
    }

    /**
     * Loads the snapshot at the exact tick and restores a fresh state value.
     */
    fun loadSnapshot(worldId: PocketWorldId, tick: Long): T {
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
     */
    fun loadSnapshot(worldId: PocketWorldId, ref: PocketWorldSnapshotRef): T {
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

    private fun encodeSnapshot(world: T): String = try {
        snapshots.encode(world)
    } catch (error: PocketWorldException) {
        throw error
    } catch (error: EcsSnapshotException) {
        val code = when (error.code) {
            EcsSnapshotErrorCode.MISSING_CODEC -> PocketWorldErrorCode.MISSING_CODEC
            EcsSnapshotErrorCode.INVALID_FORMAT,
            EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
            -> PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH
            else -> PocketWorldErrorCode.INVALID_SNAPSHOT
        }
        throw PocketWorldException(code, "Cannot encode snapshot: ${error.message}", error)
    } catch (error: Exception) {
        throw PocketWorldException(PocketWorldErrorCode.INVALID_SNAPSHOT, "Cannot encode snapshot: ${error.message}", error)
    }

    private fun decodeSnapshot(worldId: PocketWorldId, record: WorldSnapshotRecord): T {
        if (record.worldId != worldId.value) {
            throw PocketWorldException(
                PocketWorldErrorCode.SNAPSHOT_WORLD_MISMATCH,
                "Snapshot belongs to world '${record.worldId}', not '${worldId.value}'",
            )
        }
        if (record.format != snapshots.format) {
            throw PocketWorldException(
                PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH,
                "Unsupported snapshot format '${record.format}' " +
                    "(expected '${snapshots.format}')",
            )
        }
        return try {
            snapshots.decode(record.payload)
        } catch (error: PocketWorldException) {
            throw error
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
        } catch (error: Exception) {
            throw PocketWorldException(
                PocketWorldErrorCode.INVALID_SNAPSHOT,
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
