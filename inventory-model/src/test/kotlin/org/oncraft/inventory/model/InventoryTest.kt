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

    @Test
    fun `detachOne reserves a single item without changing its identity`() {
        val item = ItemInstance.single("module-1", "laser_mk1")
        val original = Inventory.EMPTY.add(item)

        val (reserved, detached) = original.detachOne(item.id, "unused")!!

        assertEquals(item, detached)
        assertEquals(item, reserved.find(item.id))
        assertTrue(reserved.isInstalled(item.id))
        assertTrue(reserved.all().isEmpty())
        assertFalse(original.isInstalled(item.id))
        assertEquals(listOf(item), original.all())
    }

    @Test
    fun `detachOne splits a stack and reserves the new instance`() {
        val stack = ItemInstance.stack("stack", "laser_mk1", 3)
        val original = Inventory.EMPTY.add(stack)

        val (reserved, detached) = original.detachOne(stack.id, "module-1")!!

        assertEquals(ItemInstance.single("module-1", "laser_mk1"), detached)
        assertEquals(2, reserved.find(stack.id)!!.count)
        assertEquals(detached, reserved.find("module-1"))
        assertTrue(reserved.isInstalled("module-1"))
        assertFalse(reserved.isInstalled(stack.id))
        assertEquals(listOf(stack.copy(count = 2)), reserved.all())
        assertEquals(2, reserved.totalCount("laser_mk1"))
        assertEquals(3, original.find(stack.id)!!.count)
        assertNull(original.find("module-1"))
    }

    @Test
    fun `detachOne does not detach a missing or installed instance`() {
        val item = ItemInstance.single("module-1", "laser_mk1")
        val reserved = Inventory.EMPTY.putInstalled(item)

        assertNull(reserved.detachOne("missing", "new-id"))
        assertNull(reserved.detachOne(item.id, "new-id"))
    }

    @Test
    fun `release makes an installed item available without creating items`() {
        val item = ItemInstance.single("module-1", "laser_mk1")
        val reserved = Inventory.EMPTY.putInstalled(item)

        val released = reserved.release(item.id)
        val releasedMissing = Inventory(installedInstanceIds = setOf("missing")).release("missing")

        assertFalse(released.isInstalled(item.id))
        assertEquals(listOf(item), released.all())
        assertEquals(item, released.find(item.id))
        assertTrue(releasedMissing.all().isEmpty())
        assertFalse(releasedMissing.isInstalled("missing"))
    }

    @Test
    fun `available views exclude installed items but find still resolves them`() {
        val cargo = ItemInstance.single("cargo", "laser_mk1")
        val installed = ItemInstance.single("installed", "laser_mk1")
        val inv = Inventory.EMPTY.add(cargo).putInstalled(installed)

        assertEquals(listOf(cargo), inv.available())
        assertEquals(listOf(cargo), inv.all())
        assertEquals(listOf(cargo), inv.findByTemplate("laser_mk1"))
        assertEquals(1, inv.totalCount("laser_mk1"))
        assertEquals(installed, inv.find(installed.id))
    }

    @Test
    fun `remove and reduceInstance leave installed items untouched`() {
        val installed = ItemInstance.stack("installed", "laser_mk1", 2)
        val inv = Inventory.EMPTY.putInstalled(installed)

        assertEquals(inv, inv.remove(installed.id))
        assertEquals(inv, inv.reduceInstance(installed.id, 1))
        assertEquals(installed, inv.find(installed.id))
    }

    @Test
    fun `removeByTemplate consumes only available items`() {
        val cargo = ItemInstance.single("cargo", "laser_mk1")
        val installed = ItemInstance.single("installed", "laser_mk1")
        val inv = Inventory.EMPTY.add(cargo).putInstalled(installed)

        val after = inv.removeByTemplate("laser_mk1", 1)

        assertNull(after.find(cargo.id))
        assertEquals(installed, after.find(installed.id))
        assertThrows(IllegalArgumentException::class.java) {
            after.removeByTemplate("laser_mk1", 1)
        }
    }

    @Test
    fun `add does not stack into an installed item`() {
        val installed = ItemInstance.single("installed", "laser_mk1")
        val cargo = ItemInstance.single("cargo", "laser_mk1")
        val inv = Inventory.EMPTY.putInstalled(installed).add(cargo)

        assertEquals(installed, inv.find(installed.id))
        assertEquals(cargo, inv.find(cargo.id))
        assertEquals(listOf(cargo), inv.all())
    }

    @Test
    fun `putInstalled replaces the exact instance without stacking`() {
        val cargo = ItemInstance.stack("cargo", "laser_mk1", 2)
        val installed = ItemInstance.single("installed", "laser_mk1")
        val replacement = installed.copy(durability = 7)
        val inv = Inventory.EMPTY
            .add(cargo)
            .putInstalled(installed)
            .putInstalled(replacement)

        assertEquals(2, inv.size)
        assertEquals(replacement, inv.find(installed.id))
        assertEquals(cargo, inv.find(cargo.id))
        assertEquals(listOf(cargo), inv.all())
        assertTrue(inv.isInstalled(installed.id))
    }
}
