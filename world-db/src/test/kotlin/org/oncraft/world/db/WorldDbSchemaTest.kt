package org.oncraft.world.db

import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WorldDbSchemaTest {

    @Test
    fun `fresh file database applies schema v2 and records the migration chain`() {
        val path = TestDirs.create("schema-fresh").resolve("world.db")

        WorldDatabase.open(path).use { database ->
            assertEquals(WorldDatabase.CURRENT_SCHEMA_VERSION, database.schemaVersion())
            assertEquals(listOf(1, 2), database.appliedMigrations())
            assertEquals(path.toAbsolutePath().normalize(), database.path)
            assertEquals(false, database.inMemory)
        }
    }

    @Test
    fun `fresh in-memory database applies schema v2`() {
        WorldDatabase.openInMemory().use { database ->
            assertEquals(2, database.schemaVersion())
            assertEquals(listOf(1, 2), database.appliedMigrations())
            assertEquals(null, database.path)
            assertEquals(true, database.inMemory)
        }
    }

    @Test
    fun `v1 database migrates to v2 and keeps existing worlds`() {
        val path = TestDirs.create("schema-v1-upgrade").resolve("world.db")
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys = ON")
                for (sql in WorldDbSchema.METADATA_STATEMENTS) {
                    statement.executeUpdate(sql)
                }
                for (sql in WorldDbSchema.MIGRATIONS.first().statements) {
                    statement.executeUpdate(sql)
                }
                statement.executeUpdate("INSERT INTO schema_version(version) VALUES (1)")
                statement.executeUpdate(
                    "INSERT INTO schema_migrations(version, description) VALUES (1, 'initial')",
                )
                statement.executeUpdate(
                    """
                    INSERT INTO pocket_worlds(id, name, seed, created_tick, metadata_json)
                    VALUES ('legacy', 'Legacy', 5, 0, '{}')
                    """.trimIndent(),
                )
            }
        }

        WorldDatabase.open(path).use { database ->
            assertEquals(2, database.schemaVersion())
            assertEquals(listOf(1, 2), database.appliedMigrations())
            assertEquals("Legacy", database.getWorld("legacy")?.name)

            database.putSnapshot(
                WorldSnapshotRecord("legacy", tick = 3, format = "oncraft.ecs", payload = "{}"),
            )
            assertEquals(3L, database.latestSnapshot("legacy")?.tick)
        }
    }

    @Test
    fun `newer schema version is rejected with a migration error`() {
        val path = TestDirs.create("schema-future").resolve("world.db")
        WorldDatabase.open(path).close()

        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate("UPDATE schema_version SET version = 99")
            }
        }

        val error = assertFailsWith<WorldDbException> { WorldDatabase.open(path) }
        assertEquals(WorldDbErrorCode.MIGRATION, error.code)
    }

    @Test
    fun `schema metadata survives reopen`() {
        val path = TestDirs.create("schema-reopen").resolve("world.db")
        WorldDatabase.open(path).use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", 7L, 0L))
        }

        WorldDatabase.open(path).use { database ->
            assertEquals(2, database.schemaVersion())
            assertEquals(listOf(1, 2), database.appliedMigrations())
            assertEquals("Alpha", database.getWorld("alpha")?.name)
        }
    }
}
