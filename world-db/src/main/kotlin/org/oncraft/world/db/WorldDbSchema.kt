package org.oncraft.world.db

/**
 * SQLite schema and its migration chain.
 *
 * Version history:
 * - v1: worlds, cells, entities and commands.
 * - v2: add `world_snapshots`, a versioned full-ECS snapshot per `(world_id, tick)`.
 *
 * Every migration is applied inside one transaction with the `schema_version` /
 * `schema_migrations` update, so a failed migration leaves the previous version intact.
 *
 * The metadata tables are created before the first migration so a brand-new file can record its
 * initial version. They are intentionally tiny and contain no wall-clock columns.
 */
internal object WorldDbSchema {

    const val CURRENT_VERSION: Int = WorldDatabase.CURRENT_SCHEMA_VERSION

    internal data class Migration(
        val version: Int,
        val description: String,
        val statements: List<String>,
    )

    internal val METADATA_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS schema_version (
            version INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS schema_migrations (
            version INTEGER PRIMARY KEY NOT NULL,
            description TEXT NOT NULL
        )
        """.trimIndent(),
    )

    internal val MIGRATIONS: List<Migration> = listOf(
        Migration(
            version = 1,
            description = "initial pocket-world schema",
            statements = listOf(
                """
                CREATE TABLE IF NOT EXISTS pocket_worlds (
                    id TEXT PRIMARY KEY NOT NULL,
                    name TEXT NOT NULL,
                    seed INTEGER NOT NULL,
                    created_tick INTEGER NOT NULL CHECK (created_tick >= 0),
                    metadata_json TEXT NOT NULL
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS cells (
                    world_id TEXT NOT NULL,
                    cell_x INTEGER NOT NULL,
                    cell_z INTEGER NOT NULL,
                    lod INTEGER NOT NULL CHECK (lod >= 0),
                    payload BLOB NOT NULL,
                    updated_tick INTEGER NOT NULL CHECK (updated_tick >= 0),
                    PRIMARY KEY (world_id, cell_x, cell_z, lod),
                    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS entities (
                    world_id TEXT NOT NULL,
                    entity_index INTEGER NOT NULL CHECK (entity_index >= 0),
                    generation INTEGER NOT NULL CHECK (generation >= 0),
                    components_json TEXT NOT NULL,
                    PRIMARY KEY (world_id, entity_index, generation),
                    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS commands (
                    world_id TEXT NOT NULL,
                    tick INTEGER NOT NULL CHECK (tick >= 0),
                    sequence INTEGER NOT NULL CHECK (sequence >= 0),
                    payload BLOB NOT NULL,
                    PRIMARY KEY (world_id, tick, sequence),
                    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
                )
                """.trimIndent(),
                // Explicit ordered-scan indexes. SQLite can also use the primary keys; these make
                // the intended access paths visible and stable across schema tooling.
                """
                CREATE INDEX IF NOT EXISTS idx_cells_world_order
                    ON cells(world_id, cell_x, cell_z, lod)
                """.trimIndent(),
                """
                CREATE INDEX IF NOT EXISTS idx_entities_world_order
                    ON entities(world_id, entity_index, generation)
                """.trimIndent(),
                """
                CREATE INDEX IF NOT EXISTS idx_commands_world_order
                    ON commands(world_id, tick, sequence)
                """.trimIndent(),
            ),
        ),
        Migration(
            version = 2,
            description = "versioned world snapshots",
            statements = listOf(
                """
                CREATE TABLE IF NOT EXISTS world_snapshots (
                    world_id TEXT NOT NULL,
                    tick INTEGER NOT NULL CHECK (tick >= 0),
                    format TEXT NOT NULL,
                    payload TEXT NOT NULL,
                    PRIMARY KEY (world_id, tick),
                    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
                )
                """.trimIndent(),
                """
                CREATE INDEX IF NOT EXISTS idx_world_snapshots_world_order
                    ON world_snapshots(world_id, tick)
                """.trimIndent(),
            ),
        ),
    )
}
