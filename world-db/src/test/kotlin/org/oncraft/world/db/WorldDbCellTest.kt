package org.oncraft.world.db

import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldDbCellTest {

    private lateinit var database: WorldDatabase

    @BeforeTest
    fun setUp() {
        val path: Path = TestDirs.create("cells").resolve("world.db")
        database = WorldDatabase.open(path)
        database.createWorld(PocketWorldMeta("alpha", "Alpha", 1L, 0L))
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun `listCells is ordered by x z lod`() {
        database.putCell(CellRecord("alpha", 2L, 0L, 1, byteArrayOf(5), 0L))
        database.putCell(CellRecord("alpha", 0L, 0L, 1, byteArrayOf(4), 0L))
        database.putCell(CellRecord("alpha", 0L, -1L, 0, byteArrayOf(3), 0L))
        database.putCell(CellRecord("alpha", -1L, 0L, 0, byteArrayOf(2), 0L))
        database.putCell(CellRecord("alpha", 0L, 0L, 0, byteArrayOf(1), 0L))

        val keys = database.listCells("alpha").map { Triple(it.cellX, it.cellZ, it.lod) }
        assertEquals(
            listOf(
                Triple(-1L, 0L, 0),
                Triple(0L, -1L, 0),
                Triple(0L, 0L, 0),
                Triple(0L, 0L, 1),
                Triple(2L, 0L, 1),
            ),
            keys,
        )
    }

    @Test
    fun `different LOD variants of one cell coexist`() {
        val lod0 = CellRecord("alpha", 5L, -7L, 0, byteArrayOf(0), 1L)
        val lod1 = CellRecord("alpha", 5L, -7L, 1, byteArrayOf(1), 2L)

        database.putCell(lod0)
        database.putCell(lod1)

        assertEquals(lod0, database.getCell("alpha", 5L, -7L, 0))
        assertEquals(lod1, database.getCell("alpha", 5L, -7L, 1))
        assertNull(database.getCell("alpha", 5L, -7L, 2))
        assertEquals(2, database.listCells("alpha").size)
    }

    @Test
    fun `binary payload round-trips including zero and high bytes`() {
        val payload = byteArrayOf(0, 1, 2, 3, 127, -128, -1, 42, 0)
        val cell = CellRecord("alpha", -3L, 9L, 4, payload, 123L)

        database.putCell(cell)

        val loaded = database.getCell("alpha", -3L, 9L, 4)
        assertTrue(loaded != null)
        assertTrue(payload.contentEquals(loaded.payload))
        assertEquals(cell, loaded)
    }

    @Test
    fun `putCell upserts the exact key`() {
        database.putCell(CellRecord("alpha", 1L, 1L, 0, byteArrayOf(1), 10L))
        database.putCell(CellRecord("alpha", 1L, 1L, 0, byteArrayOf(2), 11L))

        val loaded = database.getCell("alpha", 1L, 1L, 0)
        assertTrue(loaded != null)
        assertTrue(byteArrayOf(2).contentEquals(loaded.payload))
        assertEquals(11L, loaded.updatedTick)
        assertEquals(1, database.listCells("alpha").size)
    }

    @Test
    fun `deleteCell removes only the exact key`() {
        database.putCell(CellRecord("alpha", 1L, 2L, 0, byteArrayOf(1), 0L))
        database.putCell(CellRecord("alpha", 1L, 2L, 1, byteArrayOf(2), 0L))

        assertTrue(database.deleteCell("alpha", 1L, 2L, 0))
        assertFalse(database.deleteCell("alpha", 1L, 2L, 0))
        assertNull(database.getCell("alpha", 1L, 2L, 0))
        assertEquals(1, database.listCells("alpha").size)
    }

    @Test
    fun `replaceCells applies the ordered set atomically`() {
        database.putCell(CellRecord("alpha", 9L, 9L, 0, byteArrayOf(9), 0L))
        val replacement = listOf(
            CellRecord("alpha", 2L, 0L, 0, byteArrayOf(2), 2L),
            CellRecord("alpha", -1L, 0L, 0, byteArrayOf(1), 1L),
        )

        database.replaceCells("alpha", replacement)

        assertEquals(
            listOf(
                CellRecord("alpha", -1L, 0L, 0, byteArrayOf(1), 1L),
                CellRecord("alpha", 2L, 0L, 0, byteArrayOf(2), 2L),
            ),
            database.listCells("alpha"),
        )
        assertNull(database.getCell("alpha", 9L, 9L, 0))
    }

    @Test
    fun `replaceCells rolls back on a duplicate key`() {
        val original = CellRecord("alpha", 0L, 0L, 0, byteArrayOf(1), 7L)
        database.putCell(original)

        val error = assertFailsWith<WorldDbException> {
            database.replaceCells(
                "alpha",
                listOf(
                    CellRecord("alpha", 1L, 0L, 0, byteArrayOf(2), 0L),
                    CellRecord("alpha", 1L, 0L, 0, byteArrayOf(3), 0L),
                ),
            )
        }

        assertEquals(WorldDbErrorCode.INVALID, error.code)
        assertEquals(listOf(original), database.listCells("alpha"))
        assertNull(database.getCell("alpha", 1L, 0L, 0))
    }

    @Test
    fun `replaceCells rolls back on a foreign world record`() {
        val original = CellRecord("alpha", 0L, 0L, 0, byteArrayOf(1), 7L)
        database.putCell(original)

        val error = assertFailsWith<WorldDbException> {
            database.replaceCells(
                "alpha",
                listOf(
                    CellRecord("alpha", 1L, 0L, 0, byteArrayOf(2), 0L),
                    CellRecord("other", 2L, 0L, 0, byteArrayOf(3), 0L),
                ),
            )
        }

        assertEquals(WorldDbErrorCode.INVALID, error.code)
        assertEquals(listOf(original), database.listCells("alpha"))
    }
}
