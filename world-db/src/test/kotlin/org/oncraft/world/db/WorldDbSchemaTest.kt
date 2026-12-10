package org.oncraft.world.db

import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WorldDbSchemaTest {

    @Test
    fun `fresh file database applies schema v1 and records the migration`() {
        val path = TestDirs.create("schema-fresh").resolve("world.db")

        WorldDatabase.open(path).use { database ->
            assertEquals(WorldDatabase.CURRENT_SCHEMA_VERSION, database.schemaVersion())
            assertEquals(listOf(1), database.appliedMigrations())
            assertEquals(path.toAbsolutePath().normalize(), database.path)
            assertEquals(false, database.inMemory)
        }
    }

    @Test
    fun `fresh in-memory database applies schema v1`() {
        WorldDatabase.openInMemory().use { database ->
            assertEquals(1, database.schemaVersion())
            assertEquals(listOf(1), database.appliedMigrations())
            assertEquals(null, database.path)
            assertEquals(true, database.inMemory)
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
            assertEquals(1, database.schemaVersion())
            assertEquals(listOf(1), database.appliedMigrations())
            assertEquals("Alpha", database.getWorld("alpha")?.name)
        }
    }
}
