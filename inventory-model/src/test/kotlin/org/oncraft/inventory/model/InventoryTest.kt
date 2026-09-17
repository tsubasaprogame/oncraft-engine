package org.oncraft.inventory.model

import org.oncraft.item.model.ItemFactory
import org.oncraft.item.model.ItemInstance
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class InventoryTest {

    @Test
    fun `EMPTY is empty`() {
        assertTrue(Inventory.EMPTY.isEmpty)
        assertEquals(0, Inventory.EMPTY.size)
    }

    @Test
    fun `add single item size equals 1`() {
        val item = ItemFactory.create("sword", count = 1)
        val inv = Inventory.EMPTY.add(item)
        assertEquals(1, inv.size)
    }

    @Test
    fun `add two different templateId size equals 2`() {
        val item1 = ItemFactory.create("sword")
        val item2 = ItemFactory.create("shield")
        val inv = Inventory.EMPTY.add(item1).add(item2)
        assertEquals(2, inv.size)
    }

    @Test
    fun `add compatible items merges into one stack`() {
        val item1 = ItemFactory.create("potion", count = 3)
        val item2 = ItemFactory.create("potion", count = 2)
        val inv = Inventory.EMPTY.add(item1).add(item2)
        assertEquals(1, inv.size)
        assertEquals(5, inv.totalCount("potion"))
    }

    @Test
    fun `add incompatible items different customStats size equals 2`() {
        val item1 = ItemFactory.create("sword", count = 1)
        val item2 = ItemInstance("i2", "sword", null, 1, mapOf("damage" to 5), null)
        val inv = Inventory.EMPTY.add(item1).add(item2)
        assertEquals(2, inv.size)
    }

    @Test
    fun `add with count zero throws IllegalArgumentException`() {
        val item = ItemFactory.create("potion", count = 0)
        assertThrows(IllegalArgumentException::class.java) {
            Inventory.EMPTY.add(item)
        }
    }

    @Test
    fun `find by instanceId returns item`() {
        val item = ItemFactory.create("sword")
        val inv = Inventory.EMPTY.add(item)
        assertEquals(item, inv.find(item.id))
    }

    @Test
    fun `find unknown instanceId returns null`() {
        val inv = Inventory.EMPTY
        assertNull(inv.find("nonexistent"))
    }

    @Test
    fun `findByTemplate returns only matching items`() {
        val sword = ItemFactory.create("sword")
        val shield = ItemFactory.create("shield")
        val inv = Inventory.EMPTY.add(sword).add(shield)
        assertEquals(1, inv.findByTemplate("sword").size)
        assertEquals(1, inv.findByTemplate("shield").size)
    }

    @Test
    fun `totalCount sums across all stacks`() {
        val item1 = ItemFactory.create("potion", count = 3)
        val item2 = ItemFactory.create("potion", count = 5)
        val inv = Inventory.EMPTY.add(item1).add(item2)
        assertEquals(8, inv.totalCount("potion"))
    }

    @Test
    fun `remove by instanceId deletes item`() {
        val item = ItemFactory.create("sword")
        val inv = Inventory.EMPTY.add(item).remove(item.id)
        assertEquals(0, inv.size)
    }

    @Test
    fun `remove unknown instanceId is no-op`() {
        val inv = Inventory.EMPTY.add(ItemFactory.create("sword"))
        val after = inv.remove("nonexistent")
        assertEquals(1, after.size)
    }

    @Test
    fun `removeByTemplate reduces count`() {
        val item = ItemFactory.create("potion", count = 5)
        val inv = Inventory.EMPTY.add(item).removeByTemplate("potion", 2)
        assertEquals(1, inv.size)
        assertEquals(3, inv.totalCount("potion"))
    }

    @Test
    fun `removeByTemplate throws when not enough items`() {
        val item = ItemFactory.create("potion", count = 3)
        val inv = Inventory.EMPTY.add(item)
        assertThrows(IllegalArgumentException::class.java) {
            inv.removeByTemplate("potion", 5)
        }
    }

    @Test
    fun `removeByTemplate clears slot when count equals total`() {
        val item = ItemFactory.create("potion", count = 3)
        val inv = Inventory.EMPTY.add(item).removeByTemplate("potion", 3)
        assertEquals(0, inv.size)
    }

    @Test
    fun `reduceInstance decreases count by 1`() {
        val item = ItemFactory.create("potion", count = 5)
        val inv = Inventory.EMPTY.add(item).reduceInstance(item.id, 1)
        assertEquals(4, inv.totalCount("potion"))
    }

    @Test
    fun `reduceInstance removes slot when count equals stack count`() {
        val item = ItemFactory.create("potion", count = 3)
        val inv = Inventory.EMPTY.add(item).reduceInstance(item.id, 3)
        assertEquals(0, inv.size)
    }

    @Test
    fun `reduceInstance throws when count exceeds stack count`() {
        val item = ItemFactory.create("potion", count = 3)
        val inv = Inventory.EMPTY.add(item)
        assertThrows(IllegalArgumentException::class.java) {
            inv.reduceInstance(item.id, 5)
        }
    }

    @Test
    fun `clear empties inventory`() {
        val inv = Inventory.EMPTY
            .add(ItemFactory.create("sword"))
            .add(ItemFactory.create("shield"))
            .clear()
        assertTrue(inv.isEmpty)
    }

    @Test
    fun `add does not mutate original (immutability)`() {
        val original = Inventory.EMPTY
        val item = ItemFactory.create("sword")
        val after = original.add(item)
        assertEquals(0, original.size)
        assertEquals(1, after.size)
    }

    @Test
    fun `remove does not mutate original (immutability)`() {
        val item = ItemFactory.create("sword")
        val original = Inventory.EMPTY.add(item)
        val after = original.remove(item.id)
        assertEquals(1, original.size)
        assertEquals(0, after.size)
    }
}
