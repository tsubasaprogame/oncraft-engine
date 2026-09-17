package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.LootEntry
import org.oncraft.item.model.ItemFactory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LootRollerTest {

    private val roller = LootRoller()

    @Test
    fun `empty table returns empty list`() {
        val result = roller.roll(emptyList(), Random.Default)
        assertTrue(result.isEmpty())
    }

    @Test
    fun `chance one always drops`() {
        val entries = listOf(LootEntry("credits", chance = 1.0))
        val result = roller.roll(entries, Random(42))
        assertEquals(1, result.size)
        assertEquals("credits", result[0].templateId)
    }

    @Test
    fun `chance zero never drops`() {
        val entries = listOf(LootEntry("credits", chance = 0.0))
        val result = roller.roll(entries, Random(42))
        assertTrue(result.isEmpty())
    }

    @Test
    fun `min max range produces value in range`() {
        val entries = listOf(LootEntry("credits", min = 10, max = 20, chance = 1.0))
        val result = roller.roll(entries, Random(42))
        assertEquals(1, result.size)
        assertTrue(result[0].count >= 10 && result[0].count <= 20)
    }

    @Test
    fun `count string five to fifteen produces value in range`() {
        val entries = listOf(LootEntry("credits", count = "5-15", chance = 1.0))
        val result = roller.roll(entries, Random(42))
        assertEquals(1, result.size)
        assertTrue(result[0].count >= 5 && result[0].count <= 15)
    }

    @Test
    fun `count string three produces exactly three`() {
        val entries = listOf(LootEntry("credits", count = "3", chance = 1.0))
        val result = roller.roll(entries, Random(42))
        assertEquals(1, result.size)
        assertEquals(3, result[0].count)
    }

    @Test
    fun `multiple entries all processed`() {
        val entries = listOf(
            LootEntry("credits", min = 10, max = 20, chance = 1.0),
            LootEntry("laser_mk1", chance = 1.0),
            LootEntry("missile", chance = 1.0)
        )
        val result = roller.roll(entries, Random(42))
        assertEquals(3, result.size)
    }

    @Test
    fun `deterministic with Random 42`() {
        val entries = listOf(LootEntry("credits", min = 10, max = 100, chance = 1.0))
        val r1 = roller.roll(entries, Random(42))
        val r2 = roller.roll(entries, Random(42))
        assertEquals(r1.size, r2.size)
        if (r1.isNotEmpty() && r2.isNotEmpty()) {
            assertEquals(r1[0].count, r2[0].count)
        }
    }
}
