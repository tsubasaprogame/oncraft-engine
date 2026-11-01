package org.oncraft.app.ship

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Бюджет энергии реактора (решение 2026-10-21).
 *
 * Игрок распределяет энергию между модулями сам. Сумма запросов включённых
 * модулей не может превысить то, что даёт реактор — иначе правило превращается
 * в «жми куда хочешь и ничего не произойдёт». Форсаж тоже из общего бюджета.
 */
class EnergyBudgetTest {

    private val costs = mapOf(
        "laser_mk1" to 5,
        "shield_mk1" to 2,
        "engine_mk1" to 3,
    )

    private fun costOf(id: String): Int = costs[id] ?: 0

    private fun slot(type: SlotType, index: Int, moduleId: String?, allocation: Int = 100) =
        Slot(type = type, index = index)
            .let { if (moduleId != null) it.withModule(moduleId) else it }
            .withAllocation(allocation)

    @Test
    fun `demand counts allocation percentage`() {
        val slots = listOf(
            slot(SlotType.WEAPON, 0, "laser_mk1", allocation = 100), // 5
            slot(SlotType.SHIELD, 1, "shield_mk1", allocation = 200), // 4
        )

        assertEquals(9, LoadoutRules.demandOf(slots, ::costOf))
    }

    @Test
    fun `disabled module is excluded from demand`() {
        val slots = listOf(
            slot(SlotType.WEAPON, 0, "laser_mk1").withEnabled(false),
            slot(SlotType.SHIELD, 1, "shield_mk1"),
        )

        assertEquals(2, LoadoutRules.demandOf(slots, ::costOf), "only the shield draws power")
    }

    @Test
    fun `zero allocation is excluded from demand`() {
        val slots = listOf(slot(SlotType.WEAPON, 0, "laser_mk1", allocation = 0))

        assertEquals(0, LoadoutRules.demandOf(slots, ::costOf))
    }

    @Test
    fun `budget left is capacity minus demand`() {
        assertEquals(26, LoadoutRules.energyBudgetLeft(demand = 9, capacity = 35))
        assertEquals(-5, LoadoutRules.energyBudgetLeft(demand = 40, capacity = 35))
    }

    @Test
    fun `raising allocation is allowed while budget remains`() {
        val slots = listOf(slot(SlotType.WEAPON, 0, "laser_mk1")) // demand 5
        val allowed = LoadoutRules.canRaiseAllocation(
            slots = slots, slotIndex = 0, step = 10,
            energyCostOf = ::costOf, capacity = 10,
        )

        assertTrue(allowed, "5 + 0 (10% of 5 rounds down) stays inside 10")
    }

    @Test
    fun `raising allocation is blocked when it would exceed the reactor`() {
        // Лазер уже на 100% = 5, реактор даёт 5 — запаса нет.
        // Шаг 10% даёт 5.5 → 5 (округление вниз), то есть реального расхода нет,
        // поэтому проверяем шаг, который действительно тронет бюджет: 200% = 10.
        val slots = listOf(slot(SlotType.WEAPON, 0, "laser_mk1", allocation = 100))

        assertTrue(
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 0, step = 100,
                energyCostOf = ::costOf, capacity = 10,
            ),
            "100% -> 200% doubles demand 5 -> 10, exactly the capacity",
        )

        assertFalse(
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 0, step = 150,
                energyCostOf = ::costOf, capacity = 10,
            ),
            "250% would need more than the reactor gives",
        )
    }

    @Test
    fun `raising is blocked when reactor is already at its limit`() {
        // Два модуля уже выбирают весь бюджет.
        val slots = listOf(
            slot(SlotType.WEAPON, 0, "laser_mk1", allocation = 100), // 5
            slot(SlotType.ENGINE, 1, "engine_mk1", allocation = 100), // 3
        ) // demand 8, capacity 8

        assertFalse(
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 1, step = 100,
                energyCostOf = ::costOf, capacity = 8,
            ),
            "6 more would exceed the reactor",
        )
    }

    @Test
    fun `cannot raise a disabled module`() {
        val slots = listOf(slot(SlotType.WEAPON, 0, "laser_mk1").withEnabled(false))

        assertFalse(
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 0, step = 10,
                energyCostOf = ::costOf, capacity = 100,
            ),
            "switch the module on first",
        )
    }

    @Test
    fun `allocation cannot exceed the maximum`() {
        val slots = listOf(slot(SlotType.WEAPON, 0, "laser_mk1", allocation = Slot.MAX_ALLOCATION))

        assertFalse(
            LoadoutRules.canRaiseAllocation(
                slots = slots, slotIndex = 0, step = 10,
                energyCostOf = ::costOf, capacity = 1000,
            ),
            "200% is the ceiling",
        )
    }

    @Test
    fun `unknown slot index is rejected`() {
        assertFalse(
            LoadoutRules.canRaiseAllocation(
                slots = emptyList(), slotIndex = 42, step = 10,
                energyCostOf = ::costOf, capacity = 100,
            )
        )
    }
}
