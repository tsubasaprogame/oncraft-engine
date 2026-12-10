package org.oncraft.procgen

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProcgenCollectionsTest {

    private val base = listOf("a", "b", "c", "d", "e", "f")

    @Test
    fun `shuffle is an exact deterministic permutation for seed 123`() {
        assertEquals(
            listOf("b", "c", "f", "a", "e", "d"),
            ProcgenCollections.shuffle(base, SeededRandom(123L)),
        )
    }

    @Test
    fun `shuffle is an exact deterministic permutation for seed 7`() {
        assertEquals(
            listOf("d", "a", "f", "e", "c", "b"),
            ProcgenCollections.shuffle(base, SeededRandom(7L)),
        )
    }

    @Test
    fun `shuffle does not mutate the source and returns a new list`() {
        val source = base.toMutableList()
        val shuffled = ProcgenCollections.shuffle(source, SeededRandom(123L))
        assertEquals(base, source)
        assertEquals(base.sorted(), shuffled.sorted())
        assertTrue(shuffled !== source)
    }

    @Test
    fun `shuffle of empty and singleton lists consumes no randomness`() {
        val rng = SeededRandom(11L)
        val control = SeededRandom(11L)
        assertEquals(emptyList<String>(), ProcgenCollections.shuffle(emptyList(), rng))
        assertEquals(listOf("only"), ProcgenCollections.shuffle(listOf("only"), rng))
        assertEquals(control.nextLong(), rng.nextLong())
    }

    @Test
    fun `sample returns an exact element for a fixed seed`() {
        assertEquals("d", ProcgenCollections.sample(base, SeededRandom(123L)))
    }

    @Test
    fun `sample returns null for an empty list without consuming randomness`() {
        val rng = SeededRandom(3L)
        val control = SeededRandom(3L)
        assertNull(ProcgenCollections.sample(emptyList(), rng))
        assertEquals(control.nextLong(), rng.nextLong())
    }

    @Test
    fun `sampleWithoutReplacement is exact and distinct`() {
        val source = base.toMutableList()
        val result = ProcgenCollections.sampleWithoutReplacement(source, 3, SeededRandom(123L))
        assertEquals(listOf("d", "f", "c"), result)
        assertEquals(base, source)
        assertEquals(result.size, result.toSet().size)
    }

    @Test
    fun `sampleWithoutReplacement count zero consumes no randomness`() {
        val rng = SeededRandom(17L)
        val control = SeededRandom(17L)
        assertEquals(
            emptyList<String>(),
            ProcgenCollections.sampleWithoutReplacement(base, 0, rng),
        )
        assertEquals(control.nextLong(), rng.nextLong())
    }

    @Test
    fun `sampleWithoutReplacement can return a full permutation`() {
        val result = ProcgenCollections.sampleWithoutReplacement(base, base.size, SeededRandom(9L))
        assertEquals(base.sorted(), result.sorted())
        assertEquals(result.size, result.toSet().size)
    }

    @Test
    fun `sampleWithoutReplacement rejects invalid counts`() {
        val rng = SeededRandom(1L)
        assertFailsWith<IllegalArgumentException> {
            ProcgenCollections.sampleWithoutReplacement(base, -1, rng)
        }
        assertFailsWith<IllegalArgumentException> {
            ProcgenCollections.sampleWithoutReplacement(base, base.size + 1, rng)
        }
    }

    @Test
    fun `weightedPick convenience overloads agree`() {
        val entries = listOf(
            WeightedEntry("a", 1.0),
            WeightedEntry("b", 2.0),
            WeightedEntry("c", 3.0),
        )
        val table = WeightedTable(entries)
        assertEquals(
            weightedPick(entries, SeededRandom(42L)),
            weightedPick(table, SeededRandom(42L)),
        )
    }
}
