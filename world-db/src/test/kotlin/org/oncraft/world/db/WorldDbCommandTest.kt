package org.oncraft.world.db

import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorldDbCommandTest {

    private lateinit var database: WorldDatabase

    @BeforeTest
    fun setUp() {
        val path: Path = TestDirs.create("commands").resolve("world.db")
        database = WorldDatabase.open(path)
        database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun `command log is ordered by tick then sequence regardless of append order`() {
        database.appendCommand(CommandRecord("alpha", 10L, 2L, byteArrayOf(3)))
        database.appendCommand(CommandRecord("alpha", 5L, 0L, byteArrayOf(1)))
        database.appendCommand(CommandRecord("alpha", 10L, 1L, byteArrayOf(2)))

        val keys = database.listCommands("alpha").map { it.tick to it.sequence }
        assertEquals(listOf(5L to 0L, 10L to 1L, 10L to 2L), keys)
    }

    @Test
    fun `one tick may contain several ordered sequence numbers`() {
        database.appendCommand(CommandRecord("alpha", 7L, 1L, byteArrayOf(1)))
        database.appendCommand(CommandRecord("alpha", 7L, 0L, byteArrayOf(0)))

        assertEquals(listOf(0L, 1L), database.listCommands("alpha").map { it.sequence })
    }

    @Test
    fun `duplicate command key is rejected`() {
        val command = CommandRecord("alpha", 3L, 4L, byteArrayOf(1))
        database.appendCommand(command)

        val error = assertFailsWith<WorldDbException> {
            database.appendCommand(CommandRecord("alpha", 3L, 4L, byteArrayOf(2)))
        }
        assertEquals(WorldDbErrorCode.DUPLICATE, error.code)
        assertEquals(listOf(command), database.listCommands("alpha"))
    }

    @Test
    fun `command payload round-trips as binary`() {
        val payload = byteArrayOf(0, 1, 2, 127, -128, -1)
        database.appendCommand(CommandRecord("alpha", 1L, 2L, payload))

        val loaded = database.listCommands("alpha").single()
        assertTrue(payload.contentEquals(loaded.payload))
        assertEquals(1L, loaded.tick)
        assertEquals(2L, loaded.sequence)
    }
}
