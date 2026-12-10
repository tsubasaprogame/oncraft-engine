package org.oncraft.procgen

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SeededRandomTest {

    @Test
    fun `splitmix64 matches documented seed 0 test vectors`() {
        val rng = SeededRandom(0L)
        val expected = listOf(
            0xE220A8397B1DCDAFuL.toLong(),
            0x6E789E6AA1B965F4uL.toLong(),
            0x06C45D188009454FuL.toLong(),
            0xF88BB8A8724C81ECuL.toLong(),
            0x1B39896A51A8749BuL.toLong(),
            0x53CB9F0C747EA2EAuL.toLong(),
            0x2C829ABE1F4532E1uL.toLong(),
            0xC584133AC916AB3CuL.toLong(),
        )
        assertEquals(expected, List(expected.size) { rng.nextLong() })
    }

    @Test
    fun `splitmix64 matches documented seed 42 test vectors`() {
        val rng = SeededRandom(42L)
        val expected = listOf(
            0xBDD732262FEB6E95uL.toLong(),
            0x28EFE333B266F103uL.toLong(),
            0x47526757130F9F52uL.toLong(),
            0x581CE1FF0E4AE394uL.toLong(),
            0x09BC585A244823F2uL.toLong(),
            0xDE4431FA3C80DB06uL.toLong(),
            0x37E9671C45376D5DuL.toLong(),
            0xCCF635EE9E9E2FA4uL.toLong(),
        )
        assertEquals(expected, List(expected.size) { rng.nextLong() })
    }

    @Test
    fun `same seed produces the same long sequence`() {
        val first = SeededRandom(2026L)
        val second = SeededRandom(2026L)
        assertEquals(
            List(64) { first.nextLong() },
            List(64) { second.nextLong() },
        )
    }

    @Test
    fun `different seeds produce different sequences`() {
        val firstRng = SeededRandom(1L)
        val secondRng = SeededRandom(2L)
        val first = List(32) { firstRng.nextLong() }
        val second = List(32) { secondRng.nextLong() }
        assertNotEquals(first, second)
    }

    @Test
    fun `bounded long sequence is stable for seed 123`() {
        val rng = SeededRandom(123L)
        val actual = List(10) { rng.nextLong(10L) }
        assertEquals(listOf(7L, 4L, 0L, 5L, 1L, 8L, 7L, 8L, 0L, 4L), actual)
    }

    @Test
    fun `bounded int sequence is stable for seed 777`() {
        val rng = SeededRandom(777L)
        val actual = List(12) { rng.nextInt(10) }
        assertEquals(listOf(7, 6, 8, 1, 0, 2, 2, 4, 3, 0, 4, 9), actual)
    }

    @Test
    fun `bounded values are always inside the requested range`() {
        val bounds = listOf(1L, 2L, 3L, 6L, 10L, 100L, 1000L, Long.MAX_VALUE)
        for (bound in bounds) {
            val rng = SeededRandom(bound)
            repeat(2_000) {
                val value = rng.nextLong(bound)
                assertTrue(value >= 0L && value < bound, "value=$value bound=$bound")
            }
        }

        val intRng = SeededRandom(99L)
        repeat(5_000) {
            val value = intRng.nextInt(17)
            assertTrue(value in 0 until 17, "value=$value")
        }
    }

    @Test
    fun `range overload is inclusive lower and exclusive upper`() {
        val rng = SeededRandom(321L)
        repeat(1_000) {
            val value = rng.nextInt(-5, 6)
            assertTrue(value in -5..5, "value=$value")
        }
    }

    @Test
    fun `invalid bounds are rejected`() {
        val rng = SeededRandom(1L)
        assertFailsWith<IllegalArgumentException> { rng.nextLong(0L) }
        assertFailsWith<IllegalArgumentException> { rng.nextLong(-1L) }
        assertFailsWith<IllegalArgumentException> { rng.nextLong(Long.MIN_VALUE) }
        assertFailsWith<IllegalArgumentException> { rng.nextInt(0) }
        assertFailsWith<IllegalArgumentException> { rng.nextInt(-7) }
        assertFailsWith<IllegalArgumentException> { rng.nextInt(5, 5) }
        assertFailsWith<IllegalArgumentException> { rng.nextInt(10, 5) }
    }

    @Test
    fun `double and float values are in the unit interval`() {
        val doubleRng = SeededRandom(5L)
        repeat(5_000) {
            val value = doubleRng.nextDouble()
            assertTrue(value >= 0.0 && value < 1.0, "value=$value")
        }

        val floatRng = SeededRandom(5L)
        repeat(5_000) {
            val value = floatRng.nextFloat()
            assertTrue(value >= 0.0f && value < 1.0f, "value=$value")
        }
    }

    @Test
    fun `boolean sequence is stable for seed 5`() {
        val rng = SeededRandom(5L)
        assertEquals(listOf(false, false, true, true), List(4) { rng.nextBoolean() })
    }

    @Test
    fun `seedOf is stable and independent of JVM charset`() {
        val expected = mapOf(
            "" to -780787492076525413L,
            "dungeon" to 345134115579391170L,
            "loot" to 8404231764342784662L,
            "wave" to -1344065899127272380L,
            "alpha" to 8596495612706370024L,
            "beta" to -1152702589536533100L,
        )
        for ((name, seed) in expected) {
            assertEquals(seed, SeededRandom.seedOf(name), "name='$name'")
            assertEquals(seed, SeededRandom.seedOf(name), "repeat name='$name'")
        }
        assertNotEquals(SeededRandom.seedOf("loot"), SeededRandom.seedOf("Loot"))
    }

    @Test
    fun `fork is deterministic and does not advance the parent`() {
        val parent = SeededRandom(42L)
        val untouched = SeededRandom(42L)
        val child = parent.fork(2L)

        assertEquals(2949826092126892291L, child.seed)
        assertEquals(untouched.nextLong(), parent.nextLong())
        val freshChild = SeededRandom(2949826092126892291L)
        assertEquals(
            List(16) { child.nextLong() },
            List(16) { freshChild.nextLong() },
        )
    }

    @Test
    fun `different streams produce different sequences`() {
        val parent = SeededRandom(42L)
        val first = parent.fork(1L)
        val second = parent.fork(2L)
        assertNotEquals(
            List(32) { first.nextLong() },
            List(32) { second.nextLong() },
        )

        val namedParent = SeededRandom(42L)
        val loot = namedParent.stream("loot")
        val wave = namedParent.stream("wave")
        assertNotEquals(
            List(32) { loot.nextLong() },
            List(32) { wave.nextLong() },
        )
        val lootAgain = namedParent.stream("loot")
        val lootControl = seededSequence(loot.seed, 16)
        assertEquals(seededSequence(lootAgain.seed, 16), lootControl)
        assertEquals(lootControl, seededSequence(namedParent.stream("loot").seed, 16))
    }

    private fun seededSequence(seed: Long, count: Int): List<Long> {
        val rng = SeededRandom(seed)
        return List(count) { rng.nextLong() }
    }

    @Test
    fun `fork of seed zero stream zero is documented`() {
        assertEquals(0L, SeededRandom(0L).fork(0L).seed)
        assertEquals(-2152535657050944081L, SeededRandom(0L).fork(1L).seed)
    }

    @Test
    fun `mix64 is stable and differs for adjacent inputs`() {
        assertEquals(0L, SeededRandom.mix64(0L))
        assertEquals(-2152535657050944081L, SeededRandom.mix64(SeededRandom.GOLDEN_GAMMA))
        assertNotEquals(SeededRandom.mix64(1L), SeededRandom.mix64(2L))
    }
}
