package org.oncraft.item.model

import org.oncraft.entity.model.EntityType
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ItemInstanceTest {

    @Test
    fun `single item isStackable is false`() {
        val item = ItemInstance.single("i1", "sword")
        assertFalse(item.isStackable)
    }

    @Test
    fun `stacked item isStackable is true`() {
        val item = ItemInstance.stack("i1", "potion", 5)
        assertTrue(item.isStackable)
    }

    @Test
    fun `single fallback name equals templateId`() {
        val item = ItemInstance.single("i1", "sword")
        assertEquals("sword", item.name)
        assertNull(item.customName)
    }

    @Test
    fun `single with customName returns customName`() {
        val item = ItemInstance("i1", "sword", "Клинок", 1, emptyMap(), null)
        assertEquals("Клинок", item.name)
    }

    @Test
    fun `canStackWith same templateId and customStats returns true`() {
        val a = ItemInstance("i1", "sword", null, 1, mapOf("damage" to 5), null)
        val b = ItemInstance("i2", "sword", null, 1, mapOf("damage" to 5), null)
        assertTrue(a.canStackWith(b))
    }

    @Test
    fun `canStackWith different templateId returns false`() {
        val a = ItemInstance("i1", "sword", null, 1, emptyMap(), null)
        val b = ItemInstance("i2", "shield", null, 1, emptyMap(), null)
        assertFalse(a.canStackWith(b))
    }

    @Test
    fun `canStackWith same templateId different customStats returns false`() {
        val a = ItemInstance("i1", "sword", null, 1, mapOf("damage" to 5), null)
        val b = ItemInstance("i2", "sword", null, 1, mapOf("damage" to 10), null)
        assertFalse(a.canStackWith(b))
    }

    @Test
    fun `withCount returns new instance with count`() {
        val item = ItemInstance.single("i1", "potion")
        val updated = item.withCount(3)
        assertEquals(3, updated.count)
        assertEquals("i1", updated.id)
    }

    @Test
    fun `withCount zero throws IllegalArgumentException`() {
        val item = ItemInstance.single("i1", "potion")
        assertThrows(IllegalArgumentException::class.java) {
            item.withCount(0)
        }
    }

    @Test
    fun `withCount negative throws IllegalArgumentException`() {
        val item = ItemInstance.single("i1", "potion")
        assertThrows(IllegalArgumentException::class.java) {
            item.withCount(-1)
        }
    }

    @Test
    fun `withDurability returns new instance`() {
        val item = ItemInstance("i1", "sword", null, 1, emptyMap(), 100)
        val updated = item.withDurability(50)
        assertEquals(50, updated.durability)
        assertEquals("i1", updated.id)
    }

    @Test
    fun `withDurability negative throws exception`() {
        val item = ItemInstance("i1", "sword", null, 1, emptyMap(), 100)
        assertThrows(IllegalArgumentException::class.java) {
            item.withDurability(-1)
        }
    }

    @Test
    fun `stats returns customStats`() {
        val stats = mapOf("damage" to 5, "speed" to 2)
        val item = ItemInstance("i1", "sword", null, 1, stats, null)
        assertEquals(stats, item.stats)
    }

    @Test
    fun `type returns EntityType ITEM`() {
        val item = ItemInstance.single("i1", "sword")
        assertEquals(EntityType.ITEM, item.type)
    }
}
