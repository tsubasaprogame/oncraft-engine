package org.oncraft.world.db

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldDbSnapshotTest {

    private fun record(tick: Long, payload: String = """{"tick":$tick}"""): WorldSnapshotRecord =
        WorldSnapshotRecord("alpha", tick, "oncraft.ecs", payload)

    @Test
    fun `snapshots are ordered by tick and latest picks the highest`() {
        WorldDatabase.openInMemory().use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
            database.putSnapshot(record(20L))
            database.putSnapshot(record(0L))
            database.putSnapshot(record(10L))
            database.putSnapshot(record(5L))

            assertEquals(listOf(0L, 5L, 10L, 20L), database.listSnapshots("alpha").map { it.tick })
            assertEquals(20L, database.latestSnapshot("alpha")?.tick)
            assertEquals(record(10L), database.getSnapshot("alpha", 10L))
            assertNull(database.getSnapshot("alpha", 7L))
        }
    }

    @Test
    fun `putSnapshot replaces the payload for the same tick`() {
        WorldDatabase.openInMemory().use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
            database.putSnapshot(record(5L, "first"))
            database.putSnapshot(record(5L, "second"))

            assertEquals(listOf(record(5L, "second")), database.listSnapshots("alpha"))
            assertEquals(1, database.listSnapshots("alpha").size)
        }
    }

    @Test
    fun `snapshot formats and payloads survive reopen`() {
        val path = TestDirs.create("snapshot-reopen").resolve("world.db")
        val snapshots = listOf(
            WorldSnapshotRecord("alpha", 0L, "oncraft.ecs", """{"format":"oncraft.ecs"}"""),
            WorldSnapshotRecord("alpha", 40L, "oncraft.ecs", """{"tick":40}"""),
        )
        WorldDatabase.open(path).use { database ->
            database.createWorldWithSnapshots(
                PocketWorldMeta("alpha", "Alpha", 9L, 0L),
                snapshots,
            )
        }

        WorldDatabase.open(path).use { database ->
            assertEquals(snapshots, database.listSnapshots("alpha"))
            assertEquals(40L, database.latestSnapshot("alpha")?.tick)
        }
    }

    @Test
    fun `createWorldWithSnapshots rolls back the world when a tick repeats`() {
        WorldDatabase.openInMemory().use { database ->
            val world = PocketWorldMeta("alpha", "Alpha", 1L, 0L)
            val error = assertFailsWith<WorldDbException> {
                database.createWorldWithSnapshots(world, listOf(record(5L), record(5L, "other")))
            }
            assertEquals(WorldDbErrorCode.DUPLICATE, error.code)
            assertNull(database.getWorld("alpha"))
            assertFalse(database.deleteWorld("alpha"))
        }
    }

    @Test
    fun `createWorldWithSnapshots rejects a snapshot owned by another world`() {
        WorldDatabase.openInMemory().use { database ->
            val world = PocketWorldMeta("alpha", "Alpha", 1L, 0L)
            val error = assertFailsWith<WorldDbException> {
                database.createWorldWithSnapshot(
                    world,
                    WorldSnapshotRecord("beta", 0L, "oncraft.ecs", "{}"),
                )
            }
            assertEquals(WorldDbErrorCode.INVALID, error.code)
            assertNull(database.getWorld("alpha"))
        }
    }

    @Test
    fun `deleteSnapshot removes one tick without touching neighbours`() {
        WorldDatabase.openInMemory().use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
            database.putSnapshot(record(0L))
            database.putSnapshot(record(1L))

            assertTrue(database.deleteSnapshot("alpha", 0L))
            assertFalse(database.deleteSnapshot("alpha", 0L))
            assertEquals(listOf(1L), database.listSnapshots("alpha").map { it.tick })
        }
    }

    @Test
    fun `snapshot validation rejects blank fields and negative ticks`() {
        WorldDatabase.openInMemory().use { database ->
            database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))

            assertEquals(
                WorldDbErrorCode.INVALID,
                assertFailsWith<WorldDbException> {
                    database.putSnapshot(WorldSnapshotRecord("alpha", -1L, "oncraft.ecs", "{}"))
                }.code,
            )
            assertEquals(
                WorldDbErrorCode.INVALID,
                assertFailsWith<WorldDbException> {
                    database.putSnapshot(WorldSnapshotRecord("alpha", 0L, " ", "{}"))
                }.code,
            )
            assertEquals(
                WorldDbErrorCode.INVALID,
                assertFailsWith<WorldDbException> {
                    database.putSnapshot(WorldSnapshotRecord("alpha", 0L, "oncraft.ecs", " "))
                }.code,
            )
        }
    }
}
