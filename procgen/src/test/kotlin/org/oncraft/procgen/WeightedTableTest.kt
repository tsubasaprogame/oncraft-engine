package org.oncraft.procgen

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WeightedTableTest {

    private val entries = listOf(
        WeightedEntry("a", 1.0),
        WeightedEntry("b", 2.0),
        WeightedEntry("c", 3.0),
        WeightedEntry("d", 4.0),
    )

    @Test
    fun `weighted picks are exact for fixed seeds`() {
        val table = WeightedTable(entries)
        assertEquals("c", table.pick(SeededRandom(1L)))
        assertEquals("c", table.pick(SeededRandom(2L)))
        assertEquals("b", table.pick(SeededRandom(3L)))
        assertEquals("d", table.pick(SeededRandom(42L)))
        assertEquals("b", table.pick(SeededRandom(99L)))
        assertEquals("d", table.pick(SeededRandom(123L)))
    }

    @Test
    fun `pickIndex is always in range and agrees with pick`() {
        val table = WeightedTable(entries)
        val rng = SeededRandom(1234L)
        repeat(5_000) {
            val index = table.pickIndex(rng)
            assertTrue(index in entries.indices, "index=$index")
        }
        val indexRng = SeededRandom(1234L)
        val pickRng = SeededRandom(1234L)
        repeat(5_000) {
            val index = table.pickIndex(indexRng)
            assertEquals(entries[index].value, table.pick(pickRng))
        }
    }

    @Test
    fun `roll counts are exact for a fixed seed`() {
        val table = WeightedTable(
            listOf(
                WeightedEntry("a", 1.0, minCount = 1, maxCount = 3),
                WeightedEntry("b", 1.0, minCount = 2, maxCount = 2),
                WeightedEntry("c", 1.0, minCount = 0, maxCount = 2),
            ),
        )
        assertEquals(
            listOf(
                WeightedRoll("a", 1),
                WeightedRoll("b", 2),
                WeightedRoll("c", 0),
            ),
            table.rollCounts(SeededRandom(555L)),
        )
        assertEquals(listOf("a", "b", "b"), table.roll(SeededRandom(555L)))
    }

    @Test
    fun `roll counts stay within their inclusive ranges`() {
        val table = WeightedTable(
            listOf(
                WeightedEntry("a", 1.0, minCount = 0, maxCount = 4),
                WeightedEntry("b", 1.0, minCount = 2, maxCount = 7),
                WeightedEntry("c", 1.0, minCount = 5, maxCount = 5),
            ),
        )
        val rng = SeededRandom(808L)
        repeat(2_000) {
            val rolls = table.rollCounts(rng)
            assertTrue(rolls[0].count in 0..4, "a=${rolls[0].count}")
            assertTrue(rolls[1].count in 2..7, "b=${rolls[1].count}")
            assertEquals(5, rolls[2].count)
        }
    }

    @Test
    fun `full int count span does not overflow or consume extra randomness`() {
        val entry = WeightedEntry("x", 1.0, minCount = 0, maxCount = Int.MAX_VALUE)
        val table = WeightedTable(listOf(entry))

        val first = table.rollCount(entry, SeededRandom(7L))
        val second = table.rollCount(entry, SeededRandom(7L))
        assertEquals(first, second)

        val rng = SeededRandom(11L)
        table.rollCount(entry, rng)
        val control = SeededRandom(11L)
        control.nextLong()
        assertEquals(control.nextLong(), rng.nextLong(), "one span must consume exactly one draw")
    }

    @Test
    fun `fixed count consumes no randomness`() {
        val rng = SeededRandom(9L)
        val control = SeededRandom(9L)
        val table = WeightedTable(listOf(WeightedEntry("fixed", 1.0, minCount = 2, maxCount = 2)))
        assertEquals(2, table.rollCount(table.entries.single(), rng))
        assertEquals(control.nextLong(), rng.nextLong())
    }

    @Test
    fun `weightedTable rejects invalid tables and entries`() {
        assertFailsWith<IllegalArgumentException> { WeightedTable<String>(emptyList()) }
        assertFailsWith<IllegalArgumentException> { WeightedEntry("x", 0.0) }
        assertFailsWith<IllegalArgumentException> { WeightedEntry("x", -1.0) }
        assertFailsWith<IllegalArgumentException> { WeightedEntry("x", Double.NaN) }
        assertFailsWith<IllegalArgumentException> { WeightedEntry("x", Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> {
            WeightedEntry("x", 1.0, minCount = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            WeightedEntry("x", 1.0, minCount = 3, maxCount = 2)
        }
    }

    @Test
    fun `entries are defensively copied`() {
        val source = mutableListOf(WeightedEntry("a", 1.0))
        val table = WeightedTable(source)
        source += WeightedEntry("b", 1.0)
        assertEquals(1, table.entries.size)
    }

    @Test
    fun `total weight is the input-order sum`() {
        assertEquals(10.0, WeightedTable(entries).totalWeight)
    }
}
