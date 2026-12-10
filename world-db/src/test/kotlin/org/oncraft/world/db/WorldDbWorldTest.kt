package org.oncraft.world.db

import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldDbWorldTest {

    private fun withDatabase(prefix: String, block: (WorldDatabase, Path) -> Unit) {
        val dir = TestDirs.create(prefix)
        val path = dir.resolve("world.db")
        WorldDatabase.open(path).use { database -> block(database, path) }
    }

    @Test
    fun `world CRUD keeps metadata and sorts by id`() = withDatabase("world-crud") { database, _ ->
        val beta = PocketWorldMeta("beta", "Beta", -42L, 10L, """{"kind":"pocket"}""")
        val alpha = PocketWorldMeta("alpha", "Alpha", 7L, 0L, "{}")
        val gamma = PocketWorldMeta("gamma", "Gamma", Long.MAX_VALUE, 99L, """{"x":1}""")

        database.createWorld(beta)
        database.createWorld(gamma)
        database.createWorld(alpha)

        assertEquals(alpha, database.getWorld("alpha"))
        assertEquals(beta, database.getWorld("beta"))
        assertEquals(listOf(alpha, beta, gamma), database.listWorlds())
        assertNull(database.getWorld("missing"))
    }

    @Test
    fun `duplicate world id is rejected`() = withDatabase("world-duplicate") { database, _ ->
        val world = PocketWorldMeta("alpha", "Alpha", 1L, 0L)
        database.createWorld(world)

        val error = assertFailsWith<WorldDbException> {
            database.createWorld(world.copy(name = "Other"))
        }
        assertEquals(WorldDbErrorCode.DUPLICATE, error.code)
    }

    @Test
    fun `world-scoped reads and writes report missing worlds`() = withDatabase("world-missing") { database, _ ->
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> { database.listCells("missing") }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> { database.listSnapshots("missing") }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> { database.latestSnapshot("missing") }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> {
                database.putSnapshot(
                    WorldSnapshotRecord("missing", 0L, "oncraft.ecs", "{}"),
                )
            }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> { database.listEntities("missing") }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> { database.listCommands("missing") }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> {
                database.putCell(CellRecord("missing", 0L, 0L, 0, byteArrayOf(1), 0L))
            }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> {
                database.putEntity(EntityRecord("missing", 0, 0, "{}"))
            }.code,
        )
        assertEquals(
            WorldDbErrorCode.NOT_FOUND,
            assertFailsWith<WorldDbException> {
                database.appendCommand(CommandRecord("missing", 0L, 0L, byteArrayOf(1)))
            }.code,
        )
    }

    @Test
    fun `deleting a world cascades snapshots cells entities and commands`() = withDatabase("world-cascade") { database, _ ->
        val world = PocketWorldMeta("alpha", "Alpha", 1L, 0L)
        database.createWorld(world)
        database.putSnapshot(WorldSnapshotRecord("alpha", 0L, "oncraft.ecs", "{}"))
        database.putCell(CellRecord("alpha", 1L, 2L, 0, byteArrayOf(1, 2), 3L))
        database.putEntity(EntityRecord("alpha", 1, 2, "{}"))
        database.appendCommand(CommandRecord("alpha", 4L, 5L, byteArrayOf(6)))

        assertTrue(database.deleteWorld("alpha"))
        assertFalse(database.deleteWorld("alpha"))
        assertNull(database.getWorld("alpha"))

        // Recreating the same id shows that no child rows survived the cascade.
        database.createWorld(world)
        assertEquals(emptyList(), database.listSnapshots("alpha"))
        assertEquals(emptyList(), database.listCells("alpha"))
        assertEquals(emptyList(), database.listEntities("alpha"))
        assertEquals(emptyList(), database.listCommands("alpha"))
    }

    @Test
    fun `foreign key rejects an orphan cell on a raw connection`() = withDatabase("world-fk") { database, path ->
        database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))

        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys = ON")
            }
            assertFailsWith<SQLException> {
                connection.prepareStatement(
                    """
                    INSERT INTO cells(world_id, cell_x, cell_z, lod, payload, updated_tick)
                    VALUES ('missing', 0, 0, 0, X'01', 0)
                    """.trimIndent(),
                ).use { it.executeUpdate() }
            }
        }
    }
}
