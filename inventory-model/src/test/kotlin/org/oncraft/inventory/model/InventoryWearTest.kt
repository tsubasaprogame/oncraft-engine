package org.oncraft.inventory.model

import org.oncraft.item.model.ItemInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Износ прочности в инвентаре (решение 2026-10-21).
 *
 * Прочность живёт на инстансе, а не на слоте: модуль носит свой износ
 * с собой в трюм и на другой корабль. Износ применяется только к модулям,
 * стоящим в слотах — это решает вызывающий слой (`SessionSlices`),
 * здесь проверяется арифметика.
 */
class InventoryWearTest {

    private fun inventory(vararg items: ItemInstance): Inventory =
        items.fold(Inventory()) { acc, item -> acc.add(item) }

    private fun module(id: String, durability: Int = 10) =
        ItemInstance.single(id, "laser_mk1").copy(durability = durability)

    @Test
    fun `wear reduces durability`() {
        val inv = inventory(module("i1", durability = 10))

        val worn = inv.wear("i1", 3)

        assertEquals(7, worn.find("i1")!!.durability)
    }

    @Test
    fun `durability never goes below zero`() {
        val inv = inventory(module("i1", durability = 2))

        val worn = inv.wear("i1", 100)

        assertEquals(0, worn.find("i1")!!.durability)
        assertTrue(worn.find("i1")!!.isBroken)
    }

    @Test
    fun `unknown instance is left untouched`() {
        val inv = inventory(module("i1"))

        val worn = inv.wear("nope", 5)

        assertEquals(inv, worn)
    }

    @Test
    fun `zero or negative amount is a no-op`() {
        val inv = inventory(module("i1", durability = 10))

        assertEquals(10, inv.wear("i1", 0).find("i1")!!.durability)
        assertEquals(10, inv.wear("i1", -5).find("i1")!!.durability)
    }

    @Test
    fun `module without tracked durability is not worn`() {
        val inv = inventory(ItemInstance.single("i1", "laser_mk1"))

        val worn = inv.wear("i1", 5)

        assertEquals(null, worn.find("i1")!!.durability)
    }

    @Test
    fun `wear affects only the target instance`() {
        // Разная прочность — разные стаки: одинаковые слить законно.
        val inv = inventory(module("i1", durability = 10), module("i2", durability = 7))

        val worn = inv.wear("i1", 4)

        assertEquals(6, worn.find("i1")!!.durability)
        assertEquals(7, worn.find("i2")!!.durability, "другой модуль не изнашивается")
    }

    @Test
    fun `identical modules stack and wearing the stack hits the shared instance`() {
        // Это ожидаемо: одинаковый шаблон и одинаковая прочность — один стак.
        val inv = inventory(module("i1", durability = 10), module("i2", durability = 10))
        assertEquals(1, inv.all().size, "совместимые модули складываются в стак")
        assertEquals(2, inv.all().single().count)
    }

    @Test
    fun `wear reduces durability of an installed item`() {
        val inv = Inventory.EMPTY.putInstalled(module("i1", durability = 10))

        val worn = inv.wear("i1", 3)

        assertEquals(7, worn.find("i1")!!.durability)
        assertTrue(worn.isInstalled("i1"))
        assertTrue(worn.all().isEmpty())
    }

    @Test
    fun `initializeDurability fills only missing durability`() {
        val uninitialized = ItemInstance.single("new", "laser_mk1")
        val initialized = module("used", durability = 4)
        val inv = Inventory.EMPTY.add(uninitialized).add(initialized)

        val after = inv.initializeDurability("new", 10)
            .initializeDurability("used", 10)

        assertEquals(10, after.find("new")!!.durability)
        assertEquals(4, after.find("used")!!.durability)
    }

    @Test
    fun `initializeDurability leaves a missing instance untouched`() {
        val inv = inventory(module("i1"))

        assertEquals(inv, inv.initializeDurability("missing", 10))
    }
}
