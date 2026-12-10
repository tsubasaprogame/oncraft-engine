package org.oncraft.world.db

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldDbLifecycleTest {

    @Test
    fun `file database survives close and reopen`() {
        val path = TestDirs.create("lifecycle-reopen").resolve("world.db")
        val world = PocketWorldMeta("alpha", "Alpha", -5L, 3L, """{"kind":"test"}""")
        val cell = CellRecord("alpha", -2L, 4L, 1, byteArrayOf(9, 0, -1), 12L)
        val entity = EntityRecord("alpha", 3, 7, """{"hp":10}""")
        val command = CommandRecord("alpha", 12L, 0L, byteArrayOf(1, 2, 3))

        WorldDatabase.open(path).use { database ->
            database.createWorld(world)
            database.putCell(cell)
            database.putEntity(entity)
            database.appendCommand(command)
        }

        WorldDatabase.open(path).use { database ->
            assertEquals(world, database.getWorld("alpha"))
            assertEquals(listOf(cell), database.listCells("alpha"))
            assertEquals(listOf(entity), database.listEntities("alpha"))
            assertEquals(listOf(command), database.listCommands("alpha"))
        }
    }

    @Test
    fun `in-memory database is private and disappears after close`() {
        WorldDatabase.openInMemory().use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
            database.putCell(CellRecord("alpha", 0L, 0L, 0, byteArrayOf(1), 0L))
            assertEquals(1, database.listWorlds().size)
        }

        WorldDatabase.openInMemory().use { database ->
            assertEquals(emptyList(), database.listWorlds())
        }
    }

    @Test
    fun `close is idempotent and operations after close are rejected`() {
        val database = WorldDatabase.open(TestDirs.create("lifecycle-close").resolve("world.db"))
        database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
        database.close()
        database.close()

        assertEquals(
            WorldDbErrorCode.INVALID,
            assertFailsWith<WorldDbException> { database.schemaVersion() }.code,
        )
        assertEquals(
            WorldDbErrorCode.INVALID,
            assertFailsWith<WorldDbException> { database.getWorld("alpha") }.code,
        )
        assertEquals(
            WorldDbErrorCode.INVALID,
            assertFailsWith<WorldDbException> {
                database.createWorld(PocketWorldMeta("beta", "Beta", 2L, 0L))
            }.code,
        )
    }

    @Test
    fun `missing parent directory fails to open`() {
        val path = TestDirs.create("lifecycle-missing-parent")
            .resolve("does-not-exist")
            .resolve("world.db")

        val error = assertFailsWith<WorldDbException> { WorldDatabase.open(path) }
        assertEquals(WorldDbErrorCode.OPEN, error.code)
    }

    @Test
    fun `invalid inputs are rejected before touching the database`() {
        WorldDatabase.openInMemory().use { database ->
            fun assertInvalid(block: () -> Unit) {
                val error = assertFailsWith<WorldDbException> { block() }
                assertEquals(WorldDbErrorCode.INVALID, error.code)
            }

            assertInvalid { database.createWorld(PocketWorldMeta(" ", "Alpha", 1L, 0L)) }
            assertInvalid { database.createWorld(PocketWorldMeta("alpha", " ", 1L, 0L)) }
            assertInvalid { database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, -1L)) }
            assertInvalid { database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L, " ")) }
            assertInvalid { database.getWorld(" ") }
            assertInvalid { database.deleteWorld(" ") }
            assertInvalid { database.listCells(" ") }
            assertInvalid { database.getCell("alpha", 0L, 0L, -1) }
            assertInvalid { database.putCell(CellRecord("alpha", 0L, 0L, -1, byteArrayOf(), 0L)) }
            assertInvalid { database.putCell(CellRecord("alpha", 0L, 0L, 0, byteArrayOf(), -1L)) }
            assertInvalid { database.getEntity("alpha", -1, 0) }
            assertInvalid { database.putEntity(EntityRecord("alpha", -1, 0, "{}")) }
            assertInvalid { database.putEntity(EntityRecord("alpha", 0, -1, "{}")) }
            assertInvalid { database.putEntity(EntityRecord("alpha", 0, 0, " ")) }
            assertInvalid { database.appendCommand(CommandRecord("alpha", -1L, 0L, byteArrayOf())) }
            assertInvalid { database.appendCommand(CommandRecord("alpha", 0L, -1L, byteArrayOf())) }

            // Nothing above created a world or any scoped row.
            assertEquals(emptyList(), database.listWorlds())
            assertNull(database.getWorld("alpha"))
        }
    }

    @Test
    fun `empty payloads and metadata defaults are accepted`() {
        WorldDatabase.openInMemory().use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", Long.MIN_VALUE, Long.MAX_VALUE))
            database.putCell(CellRecord("alpha", Long.MIN_VALUE, Long.MAX_VALUE, 0, byteArrayOf(), 0L))
            database.appendCommand(CommandRecord("alpha", 0L, 0L, byteArrayOf()))

            assertEquals("{}", database.getWorld("alpha")?.metadataJson)
            assertEquals(0, database.getCell("alpha", Long.MIN_VALUE, Long.MAX_VALUE, 0)?.payload?.size)
            assertTrue(database.listCommands("alpha").single().payload.isEmpty())
        }
    }
}
