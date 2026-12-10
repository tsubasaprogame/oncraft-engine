package org.oncraft.world.db

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorldDbDeterminismTest {

    private data class Snapshot(
        val worlds: List<PocketWorldMeta>,
        val snapshots: List<WorldSnapshotRecord>,
        val cells: List<CellRecord>,
        val entities: List<EntityRecord>,
        val commands: List<CommandRecord>,
    )

    private fun snapshot(database: WorldDatabase): Snapshot = Snapshot(
        worlds = database.listWorlds(),
        snapshots = database.listSnapshots("alpha"),
        cells = database.listCells("alpha"),
        entities = database.listEntities("alpha"),
        commands = database.listCommands("alpha"),
    )

    /**
     * SQLite may lay out pages differently depending on insertion order, free pages and WAL
     * checkpoint timing. Determinism therefore means identical *logical* query results, not
     * byte-identical database files. This test compares ordered snapshots only.
     */
    @Test
    fun `insertion order does not change logical query results`() {
        val dir = TestDirs.create("determinism")
        val first = WorldDatabase.open(dir.resolve("first.db"))
        val second = WorldDatabase.open(dir.resolve("second.db"))
        try {
            val worlds = listOf(
                PocketWorldMeta("alpha", "Alpha", 1L, 0L, """{"a":1}"""),
                PocketWorldMeta("beta", "Beta", 2L, 1L, """{"b":2}"""),
                PocketWorldMeta("gamma", "Gamma", 3L, 2L, "{}"),
            )
            val cells = listOf(
                CellRecord("alpha", 2L, 0L, 1, byteArrayOf(5), 10L),
                CellRecord("alpha", -1L, 3L, 0, byteArrayOf(4), 11L),
                CellRecord("alpha", 0L, 0L, 0, byteArrayOf(3), 12L),
                CellRecord("alpha", 0L, 0L, 1, byteArrayOf(2), 13L),
            )
            val snapshots = listOf(
                WorldSnapshotRecord("alpha", 20L, "oncraft.ecs", """{"s":20}"""),
                WorldSnapshotRecord("alpha", 0L, "oncraft.ecs", """{"s":0}"""),
                WorldSnapshotRecord("alpha", 10L, "oncraft.ecs", """{"s":10}"""),
            )
            val entities = listOf(
                EntityRecord("alpha", 2, 0, """{"e":2}"""),
                EntityRecord("alpha", 0, 4, """{"e":0}"""),
                EntityRecord("alpha", 0, 1, """{"e":1}"""),
            )
            val commands = listOf(
                CommandRecord("alpha", 10L, 2L, byteArrayOf(3)),
                CommandRecord("alpha", 5L, 0L, byteArrayOf(1)),
                CommandRecord("alpha", 10L, 1L, byteArrayOf(2)),
            )

            for (world in worlds) first.createWorld(world)
            for (world in worlds.reversed()) second.createWorld(world)
            for (cell in cells) first.putCell(cell)
            for (cell in cells.reversed()) second.putCell(cell)
            for (snapshot in snapshots) first.putSnapshot(snapshot)
            for (snapshot in snapshots.reversed()) second.putSnapshot(snapshot)
            for (entity in entities) first.putEntity(entity)
            for (entity in entities.reversed()) second.putEntity(entity)
            for (command in commands) first.appendCommand(command)
            for (command in commands.reversed()) second.appendCommand(command)

            assertEquals(snapshot(first), snapshot(second))
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun `repeated queries are stable and survive reopen`() {
        val path = TestDirs.create("determinism-repeat").resolve("world.db")
        val expected = run {
            WorldDatabase.open(path).use { database ->
                database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
                database.putSnapshot(WorldSnapshotRecord("alpha", 1L, "oncraft.ecs", "{}"))
                database.putCell(CellRecord("alpha", 1L, 2L, 0, byteArrayOf(1, 2), 3L))
                database.putCell(CellRecord("alpha", -1L, 2L, 0, byteArrayOf(3, 4), 5L))
                database.putEntity(EntityRecord("alpha", 1, 2, """{"v":1}"""))
                database.appendCommand(CommandRecord("alpha", 1L, 0L, byteArrayOf(7)))
                snapshot(database)
            }
        }

        WorldDatabase.open(path).use { database ->
            repeat(5) {
                assertEquals(expected, snapshot(database))
            }
            // The on-disk file exists; only logical content is compared by design.
            assertTrue(java.nio.file.Files.exists(path))
        }
    }
}
