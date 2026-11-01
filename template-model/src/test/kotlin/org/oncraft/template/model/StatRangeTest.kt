package org.oncraft.template.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StatRangeTest {

    @Test
    fun `fixedReturnsMinMaxEqual`() {
        val sr = StatRange.fixed(10)
        assertEquals(10, sr.min)
        assertEquals(10, sr.max)
    }

    @Test
    fun `rollAtFixedValueReturnsThatValue`() {
        val sr = StatRange.fixed(42)
        assertEquals(42, sr.roll())
    }

    @Test
    fun `rollWithRandom42IsDeterministic`() {
        val sr = StatRange(5, 20)
        val r1 = Random(42)
        val r2 = Random(42)
        assertEquals(sr.roll(r1), sr.roll(r2))
    }

    @Test
    fun `rollAlwaysInRange`() {
        val sr = StatRange(10, 50)
        repeat(1000) {
            val v = sr.roll(Random(it))
            assertTrue(v in 10..50)
        }
    }

    @Test
    fun `constructorMinGreaterThanMaxThrows`() {
        assertFailsWith<IllegalArgumentException> {
            StatRange(10, 5)
        }
    }

    private fun assertTrue(cond: Boolean) = kotlin.test.assertTrue(cond)
}
