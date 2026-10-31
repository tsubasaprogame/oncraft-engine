package org.oncraft.combat.engine

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import java.lang.Math.floorMod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModuleTargetSelectorTest {
    private fun ship(vararg slots: Slot) = ShipInstance(
        id = "target",
        templateId = "tpl",
        slots = slots.toList(),
    )

    private fun durableSlot(index: Int, instanceId: String, type: SlotType = SlotType.WEAPON) = Slot(
        type = type,
        index = index,
        moduleId = "module-$index",
        moduleInstanceId = instanceId,
    )

    private fun select(
        ship: ShipInstance,
        volleyIndex: Int,
        durability: (String) -> Int?,
    ): Int? = ModuleTargetSelector.select(
        target = ship,
        moduleDurability = durability,
        tick = 7L,
        shooterId = "shooter",
        weaponSlotIndex = 3,
        actualTargetId = "actual-target",
        volleyIndex = volleyIndex,
    )

    private fun expectedSlot(candidateIndexes: List<Int>, volleyIndex: Int): Int {
        var hash = 17L
        hash = hash * 31L + 7L
        "shooter".forEach { hash = hash * 31L + it.code }
        hash = hash * 31L + 3L
        "actual-target".forEach { hash = hash * 31L + it.code }
        hash = hash * 31L + volleyIndex
        return candidateIndexes.sorted()[floorMod(hash, candidateIndexes.size)]
    }

    @Test
    fun `selection uses sorted durable non hull slots and stable hash`() {
        val slots = arrayOf(
            durableSlot(9, "nine"),
            durableSlot(0, "hull", SlotType.HULL),
            Slot(type = SlotType.WEAPON, index = 1, moduleId = "legacy"),
            durableSlot(2, "two"),
            durableSlot(3, "zero"),
            durableSlot(4, "missing"),
            durableSlot(5, "unknown"),
        )
        val durability = mapOf("nine" to 10, "two" to 20, "zero" to 0, "unknown" to null)

        val selected = select(ship(*slots), volleyIndex = 2) { durability[it] }
        val reversed = select(ship(*slots.reversedArray()), volleyIndex = 2) { durability[it] }

        assertEquals(expectedSlot(listOf(2, 9), volleyIndex = 2), selected)
        assertEquals(selected, reversed)
    }

    @Test
    fun `volley index participates in repeatable selection`() {
        val target = ship(*(0..7).map { durableSlot(it, "module-$it") }.toTypedArray())
        val durability: (String) -> Int? = { 10 }

        val first = select(target, volleyIndex = 0, durability = durability)
        val repeated = select(target, volleyIndex = 0, durability = durability)
        val selections = (0..7).map { select(target, volleyIndex = it, durability = durability) }

        assertEquals(first, repeated)
        assertTrue(selections.toSet().size > 1, "volleyIndex must affect the hash")
    }

    @Test
    fun `no instance backed candidates means no durability lookups`() {
        var lookups = 0
        val target = ship(
            durableSlot(0, "hull", SlotType.HULL),
            Slot(type = SlotType.WEAPON, index = 1, moduleId = "legacy"),
        )

        val selected = select(target, volleyIndex = 0) {
            lookups++
            10
        }

        assertNull(selected)
        assertEquals(0, lookups)
    }
}
