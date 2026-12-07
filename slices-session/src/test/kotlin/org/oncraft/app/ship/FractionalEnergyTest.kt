package org.oncraft.app.ship

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Дробная энергия при шаге 10% (решение 2026-10-21).
 *
 * Модуль с cost 1 при 100% даёт расход 1.0. Снимаем 10% — расход 0.9,
 * а не «тоже 1» и не «0». Целочисленное деление `cost * allocation / 100`
 * теряло дробь, поэтому бюджет вообще не реагировал на шаг.
 */
class FractionalEnergyTest {

    private val costs = mapOf("laser_mk1" to 1, "laser_mk3" to 3)

    private fun costOf(id: String): Int = costs[id] ?: 0

    private fun slot(allocation: Int, moduleId: String = "laser_mk1") =
        Slot(type = SlotType.WEAPON, index = 0)
            .withModule(moduleId)
            .withAllocation(allocation)

    @Test
    fun `full allocation costs one whole unit for cost 1`() {
        assertEquals(10, LoadoutRules.demandOfTenths(listOf(slot(100)), ::costOf))
        assertEquals(1, LoadoutRules.demandOf(listOf(slot(100)), ::costOf))
    }

    @Test
    fun `ten percent step removes a tenth of a unit`() {
        val demand = LoadoutRules.demandOfTenths(listOf(slot(90)), ::costOf)

        assertEquals(9, demand, "0.9 энергии в десятых долях")
        assertEquals("0.9", LoadoutRules.formatEnergy(demand))
    }

    @Test
    fun `dropping to zero removes the whole unit`() {
        assertEquals(0, LoadoutRules.demandOfTenths(listOf(slot(0)), ::costOf))
    }

    @Test
    fun `overdrive doubles the cost`() {
        assertEquals(20, LoadoutRules.demandOfTenths(listOf(slot(200)), ::costOf))
    }

    @Test
    fun `cost 3 module at 90 percent is 2 point 7`() {
        val demand = LoadoutRules.demandOfTenths(listOf(slot(90, "laser_mk3")), ::costOf)

        assertEquals(27, demand)
        assertEquals("2.7", LoadoutRules.formatEnergy(demand))
    }

    @Test
    fun `format shows plain numbers when there is no fraction`() {
        assertEquals("9", LoadoutRules.formatEnergy(90))
        assertEquals("0", LoadoutRules.formatEnergy(0))
        assertEquals("15", LoadoutRules.formatEnergy(150))
    }

    @Test
    fun `step constant is ten percent`() {
        assertEquals(10, Slot.ALLOCATION_STEP)
    }

    @Test
    fun `several modules sum their tenths`() {
        val slots = listOf(
            slot(90),                       // 0.9
            slot(100, "laser_mk3"),         // 3.0
        )

        assertEquals(39, LoadoutRules.demandOfTenths(slots, ::costOf), "3.9 всего")
        assertEquals("3.9", LoadoutRules.formatEnergy(39))
    }

    @Test
    fun `raise is allowed when the reactor has room for the step`() {
        // cost 1 при 90% → 0.9; шаг до 100% → 1.0. Реактор 15 — места хватает.
        val slots = listOf(slot(90))

        assertEquals(
            true,
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 0, step = Slot.ALLOCATION_STEP,
                energyCostOf = ::costOf, capacity = 15,
            ),
        )
    }

    @Test
    fun `raise is blocked when the reactor is exactly full`() {
        // Реактор ровно 1 единица: 0.9 → 1.0 влезает, а 1.0 → 1.1 уже нет.
        val slots = listOf(slot(100))

        assertEquals(
            false,
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 0, step = Slot.ALLOCATION_STEP,
                energyCostOf = ::costOf, capacity = 1,
            ),
        )
    }
}
