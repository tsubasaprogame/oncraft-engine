package org.oncraft.world.db

import java.nio.file.Path
import java.nio.file.Paths
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Persistent pocket-world storage backed by SQLite.
 *
 * This is a persistence layer for caller-owned state: pocket-world metadata, streamed cell
 * payloads, ECS entity snapshots and an optional deterministic command log. It is not a
 * replacement for `GameSave` v1, replay-autosave or the simulation clock. The deterministic
 * simulation never reads this database; callers store and load already-computed state.
 *
 * ### Ordering guarantees
 *
 * - [listWorlds] is ordered by world id.
 * - [listSnapshots] is ordered by `tick`.
 * - [listCells] is ordered by `(cellX, cellZ, lod)`.
 * - [listEntities] is ordered by `(entityIndex, generation)`.
 * - [listCommands] is ordered by `(tick, sequence)`.
 * - [replaceCells] and [replaceEntities] apply their input in that same deterministic order inside
 *   one transaction.
 *
 * ### Transactions and safety
 *
 * - `foreign_keys` is always ON; deleting a world cascades to its cells, entities and commands.
 * - Multi-row writes run in an explicit transaction and roll back on any failure.
 * - File databases use WAL journaling; in-memory databases use the in-memory journal.
 * - One connection is guarded by a lock, so one [WorldDatabase] is safe for one writer at a time.
 *   It is not a concurrent database pool and not a network service.
 * - No wall clock, auto-increment id or generated timestamp is added anywhere. Ticks and sequence
 *   numbers are supplied by the caller.
 */
class WorldDatabase private constructor(
    private val connection: Connection,
    /** Absolute database path, or `null` for [openInMemory]. */
    val path: Path?,
    /** `true` when this database lives only for the lifetime of the connection. */
    val inMemory: Boolean,
) : AutoCloseable {

    private val lock = ReentrantLock()
    private var closed = false

    companion object {
        /** Schema version written by this build. */
        const val CURRENT_SCHEMA_VERSION: Int = 2

        private const val BUSY_TIMEOUT_MILLIS = 5_000

        /**
         * Opens (or creates) a file-backed world database at [path], runs pending migrations and
         * validates the result.
         *
         * The caller owns the directory; this layer does not create parent folders or choose a
         * default location. Relative paths are resolved against the current working directory and
         * normalised to an absolute path.
         */
        @JvmStatic
        fun open(path: Path): WorldDatabase = openInternal(path, inMemory = false)

        /** Convenience overload for callers that already have a path string. */
        @JvmStatic
        fun open(path: String): WorldDatabase = open(Paths.get(path))

        /** Opens a new private in-memory database. It disappears when this instance is closed. */
        @JvmStatic
        fun openInMemory(): WorldDatabase = openInternal(path = null, inMemory = true)

        private fun openInternal(path: Path?, inMemory: Boolean): WorldDatabase {
            var opened: Connection? = null
            try {
                Class.forName("org.sqlite.JDBC")
                val url = if (inMemory) {
                    "jdbc:sqlite::memory:"
                } else {
                    val absolute = path!!.toAbsolutePath().normalize()
                    "jdbc:sqlite:$absolute"
                }
                opened = DriverManager.getConnection(url)
                val database = WorldDatabase(
                    connection = opened,
                    path = if (inMemory) null else path!!.toAbsolutePath().normalize(),
                    inMemory = inMemory,
                )
                database.configurePragmas()
                database.migrate()
                database.validateDatabase()
                opened = null // Ownership moved to the WorldDatabase instance.
                return database
            } catch (error: WorldDbException) {
                throw error
            } catch (error: Exception) {
                throw WorldDbException(
                    WorldDbErrorCode.OPEN,
                    "Cannot open world database" + (path?.let { " at $it" } ?: " (in-memory)"),
                    error,
                )
            } finally {
                opened?.let { connection ->
                    runCatching { connection.close() }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle and validation
    // ---------------------------------------------------------------------------------------------

    /** Current schema version. Useful for diagnostics and migration tests. */
    fun schemaVersion(): Int = withOpen { connection -> readSchemaVersion(connection) }

    /** Applied migration versions, ascending. */
    fun appliedMigrations(): List<Int> = withOpen { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT version FROM schema_migrations ORDER BY version").use { rows ->
                buildList {
                    while (rows.next()) add(rows.getInt(1))
                }
            }
        }
    }

    /** Closes the connection. Repeated calls are safe and do nothing. */
    override fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            try {
                if (!inMemory) {
                    // Best effort: fold the WAL back into the main file when possible. A busy
                    // checkpoint is not an error; SQLite still recovers it on the next open.
                    runCatching {
                        connection.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") }
                    }
                }
            } finally {
                try {
                    connection.close()
                } catch (error: SQLException) {
                    throw WorldDbException(WorldDbErrorCode.SQL, "Failed to close world database", error)
                }
            }
        }
    }

    private fun configurePragmas() {
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys = ON")
            statement.execute("PRAGMA busy_timeout = $BUSY_TIMEOUT_MILLIS")
            statement.execute("PRAGMA journal_mode = ${if (inMemory) "MEMORY" else "WAL"}")
            statement.execute("PRAGMA synchronous = NORMAL")
            statement.execute("PRAGMA temp_store = MEMORY")
        }
        val foreignKeys = queryInt(connection, "PRAGMA foreign_keys")
        if (foreignKeys != 1) {
            throw WorldDbException(WorldDbErrorCode.OPEN, "SQLite foreign_keys pragma is not enabled")
        }
    }

    private fun migrate() {
        try {
            connection.autoCommit = false
            try {
                for (sql in WorldDbSchema.METADATA_STATEMENTS) {
                    executeUpdate(connection, sql)
                }
                val current = readSchemaVersion(connection)
                if (current > CURRENT_SCHEMA_VERSION) {
                    throw WorldDbException(
                        WorldDbErrorCode.MIGRATION,
                        "Schema version $current is newer than supported $CURRENT_SCHEMA_VERSION",
                    )
                }
                var applied = current
                val pending = WorldDbSchema.MIGRATIONS
                    .filter { it.version > current }
                    .sortedBy { it.version }
                for (migration in pending) {
                    if (migration.version != applied + 1) {
                        throw WorldDbException(
                            WorldDbErrorCode.MIGRATION,
                            "Missing migration between schema version $applied and ${migration.version}",
                        )
                    }
                    for (sql in migration.statements) {
                        executeUpdate(connection, sql)
                    }
                    insertMigration(connection, migration.version, migration.description)
                    writeSchemaVersion(connection, migration.version)
                    applied = migration.version
                }
                if (applied != CURRENT_SCHEMA_VERSION) {
                    throw WorldDbException(
                        WorldDbErrorCode.MIGRATION,
                        "No migration path from schema version $applied to $CURRENT_SCHEMA_VERSION",
                    )
                }
                connection.commit()
            } catch (error: Throwable) {
                rollbackQuietly(connection, error)
                throw error
            } finally {
                try {
                    connection.autoCommit = true
                } catch (_: SQLException) {
                    // Preserve the original migration failure, if any.
                }
            }
        } catch (error: WorldDbException) {
            throw error
        } catch (error: Exception) {
            throw WorldDbException(WorldDbErrorCode.MIGRATION, "Failed to migrate world database", error)
        }
    }

    private fun validateDatabase() {
        val version = readSchemaVersion(connection)
        if (version != CURRENT_SCHEMA_VERSION) {
            throw WorldDbException(
                WorldDbErrorCode.MIGRATION,
                "Schema version $version does not match supported $CURRENT_SCHEMA_VERSION",
            )
        }
        connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA quick_check").use { rows ->
                while (rows.next()) {
                    val result = rows.getString(1)
                    if (result != "ok") {
                        throw WorldDbException(
                            WorldDbErrorCode.OPEN,
                            "SQLite quick_check failed: $result",
                        )
                    }
                }
            }
        }
    }

    private fun readSchemaVersion(connection: Connection): Int {
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT version FROM schema_version").use { rows ->
                var version: Int? = null
                while (rows.next()) {
                    if (version != null) {
                        throw WorldDbException(
                            WorldDbErrorCode.MIGRATION,
                            "schema_version must contain exactly one row",
                        )
                    }
                    version = rows.getInt(1)
                }
                return version ?: 0
            }
        }
    }

    private fun writeSchemaVersion(connection: Connection, version: Int) {
        val updated = connection.prepareStatement("UPDATE schema_version SET version = ?").use { statement ->
            statement.setInt(1, version)
            statement.executeUpdate()
        }
        if (updated == 0) {
            connection.prepareStatement("INSERT INTO schema_version(version) VALUES (?)").use { statement ->
                statement.setInt(1, version)
                statement.executeUpdate()
            }
        }
    }

    private fun insertMigration(connection: Connection, version: Int, description: String) {
        connection.prepareStatement(
            "INSERT INTO schema_migrations(version, description) VALUES (?, ?)",
        ).use { statement ->
            statement.setInt(1, version)
            statement.setString(2, description)
            statement.executeUpdate()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Pocket worlds
    // ---------------------------------------------------------------------------------------------

    /** Inserts a world. A duplicate id fails with [WorldDbErrorCode.DUPLICATE]. */
    fun createWorld(world: PocketWorldMeta) {
        validateWorld(world)
        withOpen { connection ->
            if (worldExists(connection, world.id)) {
                throw WorldDbException(WorldDbErrorCode.DUPLICATE, "World '${world.id}' already exists")
            }
            insertWorld(connection, world)
            Unit
        }
    }

    /** Returns the world with [id], or `null` when it does not exist. */
    fun getWorld(id: String): PocketWorldMeta? {
        validateWorldId(id)
        return withOpen { connection -> selectWorld(connection, id) }
    }

    /** All worlds, ordered by id ascending. */
    fun listWorlds(): List<PocketWorldMeta> = withOpen { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "SELECT id, name, seed, created_tick, metadata_json FROM pocket_worlds ORDER BY id",
            ).use { rows ->
                buildList {
                    while (rows.next()) add(readWorld(rows))
                }
            }
        }
    }

    /** Deletes a world and cascades to its snapshots, cells, entities and commands. Returns `false` if absent. */
    fun deleteWorld(id: String): Boolean {
        validateWorldId(id)
        return withOpen { connection ->
            connection.prepareStatement("DELETE FROM pocket_worlds WHERE id = ?").use { statement ->
                statement.setString(1, id)
                statement.executeUpdate() > 0
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Versioned world snapshots
    // ---------------------------------------------------------------------------------------------

    /**
     * Inserts or replaces one versioned snapshot payload. The key is `(worldId, tick)`.
     *
     * A missing world fails with [WorldDbErrorCode.NOT_FOUND]. Re-saving the same tick replaces the
     * previous `format` and `payload` atomically.
     */
    fun putSnapshot(snapshot: WorldSnapshotRecord) {
        validateSnapshot(snapshot)
        withOpen { connection ->
            transaction(connection) {
                requireWorld(connection, snapshot.worldId)
                insertOrReplaceSnapshot(connection, snapshot)
            }
        }
    }

    /** Returns the snapshot at the exact `(worldId, tick)` key, or `null`. */
    fun getSnapshot(worldId: String, tick: Long): WorldSnapshotRecord? {
        validateWorldId(worldId)
        validateTick(tick, "Snapshot tick")
        return withOpen { connection -> selectSnapshot(connection, worldId, tick) }
    }

    /** All snapshots of [worldId], ordered by `tick` ascending. */
    fun listSnapshots(worldId: String): List<WorldSnapshotRecord> {
        validateWorldId(worldId)
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                """
                SELECT world_id, tick, format, payload
                FROM world_snapshots
                WHERE world_id = ?
                ORDER BY tick
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, worldId)
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) add(readSnapshot(rows))
                    }
                }
            }
        }
    }

    /** The snapshot with the highest tick for [worldId], or `null` when none exists. */
    fun latestSnapshot(worldId: String): WorldSnapshotRecord? {
        validateWorldId(worldId)
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                """
                SELECT world_id, tick, format, payload
                FROM world_snapshots
                WHERE world_id = ?
                ORDER BY tick DESC
                LIMIT 1
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, worldId)
                statement.executeQuery().use { rows ->
                    if (rows.next()) readSnapshot(rows) else null
                }
            }
        }
    }

    /** Deletes one exact snapshot key. Returns `false` when the row is absent. */
    fun deleteSnapshot(worldId: String, tick: Long): Boolean {
        validateWorldId(worldId)
        validateTick(tick, "Snapshot tick")
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                "DELETE FROM world_snapshots WHERE world_id = ? AND tick = ?",
            ).use { statement ->
                statement.setString(1, worldId)
                statement.setLong(2, tick)
                statement.executeUpdate() > 0
            }
        }
    }

    /**
     * Creates a world and one snapshot in a single transaction.
     *
     * The snapshot must belong to [world]. A duplicate world, duplicate snapshot tick or any SQL
     * failure rolls back the whole creation, so a failed call leaves no world row behind.
     */
    fun createWorldWithSnapshot(world: PocketWorldMeta, snapshot: WorldSnapshotRecord) {
        createWorldWithSnapshots(world, listOf(snapshot))
    }

    /**
     * Creates a world and several snapshots in a single transaction.
     *
     * Snapshots are applied in `tick` order. Every record must belong to [world] and ticks must be
     * unique; duplicates surface as [WorldDbErrorCode.DUPLICATE] and roll back the world row too.
     */
    fun createWorldWithSnapshots(world: PocketWorldMeta, snapshots: List<WorldSnapshotRecord>) {
        validateWorld(world)
        for (snapshot in snapshots) {
            validateSnapshot(snapshot)
        }
        withOpen { connection ->
            transaction(connection) {
                if (worldExists(connection, world.id)) {
                    throw WorldDbException(
                        WorldDbErrorCode.DUPLICATE,
                        "World '${world.id}' already exists",
                    )
                }
                for (snapshot in snapshots) {
                    if (snapshot.worldId != world.id) {
                        throw WorldDbException(
                            WorldDbErrorCode.INVALID,
                            "Snapshot ${snapshot.tick} belongs to world '${snapshot.worldId}', " +
                                "not '${world.id}'",
                        )
                    }
                }
                insertWorld(connection, world)
                for (snapshot in snapshots.sortedBy { it.tick }) {
                    insertSnapshot(connection, snapshot)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Cells
    // ---------------------------------------------------------------------------------------------

    /**
     * Inserts or replaces one cell payload. The key is `(worldId, cellX, cellZ, lod)`.
     *
     * Different LODs for the same coordinate coexist as separate rows. A missing world fails with
     * [WorldDbErrorCode.NOT_FOUND].
     */
    fun putCell(cell: CellRecord) {
        validateCell(cell)
        withOpen { connection ->
            requireWorld(connection, cell.worldId)
            insertOrReplaceCell(connection, cell)
            Unit
        }
    }

    /** Returns the cell for the exact key, or `null`. */
    fun getCell(worldId: String, cellX: Long, cellZ: Long, lod: Int): CellRecord? {
        validateCellKey(worldId, lod)
        return withOpen { connection -> selectCell(connection, worldId, cellX, cellZ, lod) }
    }

    /** All cells of [worldId], ordered by `(cellX, cellZ, lod)`. */
    fun listCells(worldId: String): List<CellRecord> {
        validateWorldId(worldId)
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                """
                SELECT world_id, cell_x, cell_z, lod, payload, updated_tick
                FROM cells
                WHERE world_id = ?
                ORDER BY cell_x, cell_z, lod
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, worldId)
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) add(readCell(rows))
                    }
                }
            }
        }
    }

    /** Deletes one exact cell key. Returns `false` when the row is absent. */
    fun deleteCell(worldId: String, cellX: Long, cellZ: Long, lod: Int): Boolean {
        validateCellKey(worldId, lod)
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                "DELETE FROM cells WHERE world_id = ? AND cell_x = ? AND cell_z = ? AND lod = ?",
            ).use { statement ->
                statement.setString(1, worldId)
                statement.setLong(2, cellX)
                statement.setLong(3, cellZ)
                statement.setInt(4, lod)
                statement.executeUpdate() > 0
            }
        }
    }

    /**
     * Atomically replaces every cell of [worldId] with [cells].
     *
     * The whole delete-and-insert runs in one transaction. Validation or SQL failure rolls back,
     * leaving the previous set intact. Input is applied in `(cellX, cellZ, lod)` order; duplicate
     * keys in [cells] are rejected as [WorldDbErrorCode.INVALID].
     */
    fun replaceCells(worldId: String, cells: List<CellRecord>) {
        validateWorldId(worldId)
        withOpen { connection ->
            transaction(connection) {
                requireWorld(connection, worldId)
                connection.prepareStatement("DELETE FROM cells WHERE world_id = ?").use { statement ->
                    statement.setString(1, worldId)
                    statement.executeUpdate()
                }
                val seen = HashSet<CellKey>()
                for (cell in cells.sortedWith(CELL_ORDER)) {
                    validateCell(cell)
                    if (cell.worldId != worldId) {
                        throw WorldDbException(
                            WorldDbErrorCode.INVALID,
                            "Cell belongs to world '${cell.worldId}', not '$worldId'",
                        )
                    }
                    if (!seen.add(CellKey(cell.cellX, cell.cellZ, cell.lod))) {
                        throw WorldDbException(
                            WorldDbErrorCode.INVALID,
                            "Duplicate cell key (${cell.cellX}, ${cell.cellZ}, ${cell.lod})",
                        )
                    }
                    insertOrReplaceCell(connection, cell)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // ECS entity snapshots
    // ---------------------------------------------------------------------------------------------

    /**
     * Inserts or replaces one entity snapshot entry. The key is `(worldId, entityIndex, generation)`.
     */
    fun putEntity(entity: EntityRecord) {
        validateEntity(entity)
        withOpen { connection ->
            requireWorld(connection, entity.worldId)
            insertOrReplaceEntity(connection, entity)
            Unit
        }
    }

    /** Returns the exact entity snapshot entry, or `null`. */
    fun getEntity(worldId: String, entityIndex: Int, generation: Int): EntityRecord? {
        validateWorldId(worldId)
        validateEntityKey(entityIndex, generation)
        return withOpen { connection -> selectEntity(connection, worldId, entityIndex, generation) }
    }

    /** All entity snapshot entries of [worldId], ordered by `(entityIndex, generation)`. */
    fun listEntities(worldId: String): List<EntityRecord> {
        validateWorldId(worldId)
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                """
                SELECT world_id, entity_index, generation, components_json
                FROM entities
                WHERE world_id = ?
                ORDER BY entity_index, generation
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, worldId)
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) add(readEntity(rows))
                    }
                }
            }
        }
    }

    /**
     * Atomically replaces every entity snapshot entry of [worldId] with [entities].
     *
     * Same rollback and ordering contract as [replaceCells]; input is applied in
     * `(entityIndex, generation)` order and duplicate keys are rejected.
     */
    fun replaceEntities(worldId: String, entities: List<EntityRecord>) {
        validateWorldId(worldId)
        withOpen { connection ->
            transaction(connection) {
                requireWorld(connection, worldId)
                connection.prepareStatement("DELETE FROM entities WHERE world_id = ?").use { statement ->
                    statement.setString(1, worldId)
                    statement.executeUpdate()
                }
                val seen = HashSet<EntityKey>()
                for (entity in entities.sortedWith(ENTITY_ORDER)) {
                    validateEntity(entity)
                    if (entity.worldId != worldId) {
                        throw WorldDbException(
                            WorldDbErrorCode.INVALID,
                            "Entity belongs to world '${entity.worldId}', not '$worldId'",
                        )
                    }
                    if (!seen.add(EntityKey(entity.entityIndex, entity.generation))) {
                        throw WorldDbException(
                            WorldDbErrorCode.INVALID,
                            "Duplicate entity key (${entity.entityIndex}, ${entity.generation})",
                        )
                    }
                    insertOrReplaceEntity(connection, entity)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Deterministic command log
    // ---------------------------------------------------------------------------------------------

    /**
     * Appends one caller-owned command-log entry.
     *
     * The key is `(worldId, tick, sequence)`; a duplicate key fails with
     * [WorldDbErrorCode.DUPLICATE]. This layer neither generates nor renumbers sequence values.
     */
    fun appendCommand(command: CommandRecord) {
        validateCommand(command)
        withOpen { connection ->
            transaction(connection) {
                requireWorld(connection, command.worldId)
                if (commandExists(connection, command)) {
                    throw WorldDbException(
                        WorldDbErrorCode.DUPLICATE,
                        "Command (${command.worldId}, ${command.tick}, ${command.sequence}) already exists",
                    )
                }
                connection.prepareStatement(
                    """
                    INSERT INTO commands(world_id, tick, sequence, payload)
                    VALUES (?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    statement.setString(1, command.worldId)
                    statement.setLong(2, command.tick)
                    statement.setLong(3, command.sequence)
                    statement.setBytes(4, command.payload)
                    statement.executeUpdate()
                }
                Unit
            }
        }
    }

    /** All command-log entries of [worldId], ordered by `(tick, sequence)`. */
    fun listCommands(worldId: String): List<CommandRecord> {
        validateWorldId(worldId)
        return withOpen { connection ->
            requireWorld(connection, worldId)
            connection.prepareStatement(
                """
                SELECT world_id, tick, sequence, payload
                FROM commands
                WHERE world_id = ?
                ORDER BY tick, sequence
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, worldId)
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                CommandRecord(
                                    worldId = rows.getString("world_id"),
                                    tick = rows.getLong("tick"),
                                    sequence = rows.getLong("sequence"),
                                    payload = rows.getBytes("payload"),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // SQL helpers
    // ---------------------------------------------------------------------------------------------

    private fun insertWorld(connection: Connection, world: PocketWorldMeta) {
        connection.prepareStatement(
            """
            INSERT INTO pocket_worlds(id, name, seed, created_tick, metadata_json)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, world.id)
            statement.setString(2, world.name)
            statement.setLong(3, world.seed)
            statement.setLong(4, world.createdTick)
            statement.setString(5, world.metadataJson)
            statement.executeUpdate()
        }
    }

    private fun insertOrReplaceSnapshot(connection: Connection, snapshot: WorldSnapshotRecord) {
        connection.prepareStatement(
            """
            INSERT INTO world_snapshots(world_id, tick, format, payload)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(world_id, tick) DO UPDATE SET
                format = excluded.format,
                payload = excluded.payload
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, snapshot.worldId)
            statement.setLong(2, snapshot.tick)
            statement.setString(3, snapshot.format)
            statement.setString(4, snapshot.payload)
            statement.executeUpdate()
        }
    }

    private fun insertSnapshot(connection: Connection, snapshot: WorldSnapshotRecord) {
        connection.prepareStatement(
            """
            INSERT INTO world_snapshots(world_id, tick, format, payload)
            VALUES (?, ?, ?, ?)
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, snapshot.worldId)
            statement.setLong(2, snapshot.tick)
            statement.setString(3, snapshot.format)
            statement.setString(4, snapshot.payload)
            statement.executeUpdate()
        }
    }

    private fun selectSnapshot(
        connection: Connection,
        worldId: String,
        tick: Long,
    ): WorldSnapshotRecord? {
        connection.prepareStatement(
            """
            SELECT world_id, tick, format, payload
            FROM world_snapshots
            WHERE world_id = ? AND tick = ?
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, worldId)
            statement.setLong(2, tick)
            statement.executeQuery().use { rows ->
                return if (rows.next()) readSnapshot(rows) else null
            }
        }
    }

    private fun insertOrReplaceCell(connection: Connection, cell: CellRecord) {
        connection.prepareStatement(
            """
            INSERT INTO cells(world_id, cell_x, cell_z, lod, payload, updated_tick)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(world_id, cell_x, cell_z, lod) DO UPDATE SET
                payload = excluded.payload,
                updated_tick = excluded.updated_tick
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, cell.worldId)
            statement.setLong(2, cell.cellX)
            statement.setLong(3, cell.cellZ)
            statement.setInt(4, cell.lod)
            statement.setBytes(5, cell.payload)
            statement.setLong(6, cell.updatedTick)
            statement.executeUpdate()
        }
    }

    private fun selectCell(connection: Connection, worldId: String, x: Long, z: Long, lod: Int): CellRecord? {
        connection.prepareStatement(
            """
            SELECT world_id, cell_x, cell_z, lod, payload, updated_tick
            FROM cells
            WHERE world_id = ? AND cell_x = ? AND cell_z = ? AND lod = ?
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, worldId)
            statement.setLong(2, x)
            statement.setLong(3, z)
            statement.setInt(4, lod)
            statement.executeQuery().use { rows ->
                return if (rows.next()) readCell(rows) else null
            }
        }
    }

    private fun insertOrReplaceEntity(connection: Connection, entity: EntityRecord) {
        connection.prepareStatement(
            """
            INSERT INTO entities(world_id, entity_index, generation, components_json)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(world_id, entity_index, generation) DO UPDATE SET
                components_json = excluded.components_json
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, entity.worldId)
            statement.setInt(2, entity.entityIndex)
            statement.setInt(3, entity.generation)
            statement.setString(4, entity.componentsJson)
            statement.executeUpdate()
        }
    }

    private fun selectEntity(
        connection: Connection,
        worldId: String,
        entityIndex: Int,
        generation: Int,
    ): EntityRecord? {
        connection.prepareStatement(
            """
            SELECT world_id, entity_index, generation, components_json
            FROM entities
            WHERE world_id = ? AND entity_index = ? AND generation = ?
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, worldId)
            statement.setInt(2, entityIndex)
            statement.setInt(3, generation)
            statement.executeQuery().use { rows ->
                return if (rows.next()) readEntity(rows) else null
            }
        }
    }

    private fun commandExists(connection: Connection, command: CommandRecord): Boolean {
        connection.prepareStatement(
            "SELECT 1 FROM commands WHERE world_id = ? AND tick = ? AND sequence = ?",
        ).use { statement ->
            statement.setString(1, command.worldId)
            statement.setLong(2, command.tick)
            statement.setLong(3, command.sequence)
            statement.executeQuery().use { rows ->
                return rows.next()
            }
        }
    }

    private fun worldExists(connection: Connection, id: String): Boolean {
        connection.prepareStatement("SELECT 1 FROM pocket_worlds WHERE id = ?").use { statement ->
            statement.setString(1, id)
            statement.executeQuery().use { rows ->
                return rows.next()
            }
        }
    }

    private fun requireWorld(connection: Connection, id: String) {
        if (!worldExists(connection, id)) {
            throw WorldDbException(WorldDbErrorCode.NOT_FOUND, "World '$id' not found")
        }
    }

    private fun selectWorld(connection: Connection, id: String): PocketWorldMeta? {
        connection.prepareStatement(
            "SELECT id, name, seed, created_tick, metadata_json FROM pocket_worlds WHERE id = ?",
        ).use { statement ->
            statement.setString(1, id)
            statement.executeQuery().use { rows ->
                return if (rows.next()) readWorld(rows) else null
            }
        }
    }

    private fun readWorld(rows: ResultSet): PocketWorldMeta = PocketWorldMeta(
        id = rows.getString("id"),
        name = rows.getString("name"),
        seed = rows.getLong("seed"),
        createdTick = rows.getLong("created_tick"),
        metadataJson = rows.getString("metadata_json"),
    )

    private fun readSnapshot(rows: ResultSet): WorldSnapshotRecord = WorldSnapshotRecord(
        worldId = rows.getString("world_id"),
        tick = rows.getLong("tick"),
        format = rows.getString("format"),
        payload = rows.getString("payload"),
    )

    private fun readCell(rows: ResultSet): CellRecord = CellRecord(
        worldId = rows.getString("world_id"),
        cellX = rows.getLong("cell_x"),
        cellZ = rows.getLong("cell_z"),
        lod = rows.getInt("lod"),
        payload = rows.getBytes("payload"),
        updatedTick = rows.getLong("updated_tick"),
    )

    private fun readEntity(rows: ResultSet): EntityRecord = EntityRecord(
        worldId = rows.getString("world_id"),
        entityIndex = rows.getInt("entity_index"),
        generation = rows.getInt("generation"),
        componentsJson = rows.getString("components_json"),
    )

    private fun executeUpdate(connection: Connection, sql: String) {
        connection.createStatement().use { statement ->
            statement.executeUpdate(sql)
        }
    }

    private fun queryInt(connection: Connection, sql: String): Int {
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                return if (rows.next()) rows.getInt(1) else 0
            }
        }
    }

    private fun <T> withOpen(block: (Connection) -> T): T {
        lock.withLock {
            if (closed) {
                throw WorldDbException(WorldDbErrorCode.INVALID, "World database is closed")
            }
            return try {
                block(connection)
            } catch (error: WorldDbException) {
                throw error
            } catch (error: SQLException) {
                throw translate(error)
            }
        }
    }

    private inline fun <T> transaction(connection: Connection, block: () -> T): T {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (error: Throwable) {
            rollbackQuietly(connection, error)
            throw when (error) {
                is WorldDbException -> error
                is SQLException -> translate(error)
                else -> error
            }
        } finally {
            try {
                connection.autoCommit = previousAutoCommit
            } catch (_: SQLException) {
                // The transaction has already committed or rolled back; preserve that outcome.
            }
        }
    }

    private fun rollbackQuietly(connection: Connection, original: Throwable) {
        try {
            connection.rollback()
        } catch (rollbackError: SQLException) {
            original.addSuppressed(rollbackError)
        }
    }

    private fun translate(error: SQLException): WorldDbException {
        val message = error.message.orEmpty()
        val upper = message.uppercase(Locale.ROOT)
        val code = when {
            upper.contains("UNIQUE CONSTRAINT FAILED") || upper.contains("PRIMARY KEY") ->
                WorldDbErrorCode.DUPLICATE
            upper.contains("FOREIGN KEY CONSTRAINT FAILED") ->
                WorldDbErrorCode.NOT_FOUND
            upper.contains("CHECK CONSTRAINT FAILED") || upper.contains("NOT NULL CONSTRAINT FAILED") ->
                WorldDbErrorCode.INVALID
            else -> WorldDbErrorCode.SQL
        }
        return WorldDbException(code, message.ifBlank { "SQLite error" }, error)
    }

    // ---------------------------------------------------------------------------------------------
    // Validation
    // ---------------------------------------------------------------------------------------------

    private fun validateWorld(world: PocketWorldMeta) {
        validateWorldId(world.id)
        if (world.name.isBlank()) invalid("World name must not be blank")
        if (world.createdTick < 0) invalid("createdTick must be non-negative: ${world.createdTick}")
        if (world.metadataJson.isBlank()) invalid("metadataJson must not be blank")
    }

    private fun validateWorldId(id: String) {
        if (id.isBlank()) invalid("World id must not be blank")
    }

    private fun validateCell(cell: CellRecord) {
        validateWorldId(cell.worldId)
        if (cell.lod < 0) invalid("Cell lod must be non-negative: ${cell.lod}")
        if (cell.updatedTick < 0) invalid("updatedTick must be non-negative: ${cell.updatedTick}")
    }

    private fun validateCellKey(worldId: String, lod: Int) {
        validateWorldId(worldId)
        if (lod < 0) invalid("Cell lod must be non-negative: $lod")
    }

    private fun validateEntity(entity: EntityRecord) {
        validateWorldId(entity.worldId)
        validateEntityKey(entity.entityIndex, entity.generation)
        if (entity.componentsJson.isBlank()) invalid("componentsJson must not be blank")
    }

    private fun validateEntityKey(entityIndex: Int, generation: Int) {
        if (entityIndex < 0) invalid("entityIndex must be non-negative: $entityIndex")
        if (generation < 0) invalid("generation must be non-negative: $generation")
    }

    private fun validateCommand(command: CommandRecord) {
        validateWorldId(command.worldId)
        if (command.tick < 0) invalid("Command tick must be non-negative: ${command.tick}")
        if (command.sequence < 0) invalid("Command sequence must be non-negative: ${command.sequence}")
    }

    private fun validateSnapshot(snapshot: WorldSnapshotRecord) {
        validateWorldId(snapshot.worldId)
        validateTick(snapshot.tick, "Snapshot tick")
        if (snapshot.format.isBlank()) invalid("Snapshot format must not be blank")
        if (snapshot.payload.isBlank()) invalid("Snapshot payload must not be blank")
    }

    private fun validateTick(tick: Long, label: String) {
        if (tick < 0) invalid("$label must be non-negative: $tick")
    }

    private fun invalid(message: String): Nothing =
        throw WorldDbException(WorldDbErrorCode.INVALID, message)

    private data class CellKey(val x: Long, val z: Long, val lod: Int)

    private data class EntityKey(val index: Int, val generation: Int)
}

private val CELL_ORDER: Comparator<CellRecord> =
    compareBy<CellRecord> { it.cellX }.thenBy { it.cellZ }.thenBy { it.lod }

private val ENTITY_ORDER: Comparator<EntityRecord> =
    compareBy<EntityRecord> { it.entityIndex }.thenBy { it.generation }
