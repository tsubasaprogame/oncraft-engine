package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Настройки энергии переживают пересборку сетки слотов (решение 2026-10-21).
 *
 * Дефект: `generateSlotsFromHull` создавал слот заново и не переносил
 * `enabled` / `energyAllocation`. Любая правка лоадаута — установка или снятие
 * любого модуля — сбрасывала настройки в дефолт, поэтому кнопки +/- в панели
 * выглядели нерабочими: значение менялось и тут же откатывалось.
 */
class EnergySurvivesRecomputeTest {

    private fun hull() = HullBlueprint(
        id = "hull_mk1", name = "Light",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.HULL, 7, 0, 0),
            SlotDef(SlotType.REACTOR, 10, 0, 1),
        ),
        image = null,
    )

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                "laser_mk1", "Laser", type = SlotType.WEAPON,
                weaponSpec = org.oncraft.blueprint.model.WeaponSpec(damage = 5, range = 100),
            )
        )
        register(ModuleBlueprint("reactor_mk1", "Reactor", type = SlotType.REACTOR))
    }

    private fun ship(vararg slots: Slot) = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = slots.toList(),
    )

    private fun recompute(input: ShipInstance): ShipInstance =
        ShipStatsRecomputer.recompute(
            ship = input,
            newSlots = input.slots,
            modules = modules(),
            baseTemplate = null,
            hull = hull(),
            overloadMode = "hull",
        )

    @Test
    fun `allocation survives a recompute`() {
        val input = ship(
            Slot(type = SlotType.WEAPON, index = 0).withModule("laser_mk1").withAllocation(150),
            Slot(type = SlotType.REACTOR, index = 10).withModule("reactor_mk1"),
        )

        val out = recompute(input)
        val weapon = out.slots.first { it.index == 0 }

        assertEquals(150, weapon.energyAllocation, "allocation must not reset on recompute")
    }

    @Test
    fun `enabled flag survives a recompute`() {
        val input = ship(
            Slot(type = SlotType.WEAPON, index = 0).withModule("laser_mk1").withEnabled(false),
            Slot(type = SlotType.REACTOR, index = 10).withModule("reactor_mk1"),
        )

        val out = recompute(input)
        val weapon = out.slots.first { it.index == 0 }

        assertFalse(weapon.enabled, "switched-off module must stay off after recompute")
    }

    @Test
    fun `several recomputes do not drift the setting`() {
        var current = ship(
            Slot(type = SlotType.WEAPON, index = 0).withModule("laser_mk1").withAllocation(80),
            Slot(type = SlotType.REACTOR, index = 10).withModule("reactor_mk1"),
        )

        repeat(5) { current = recompute(current) }

        assertEquals(80, current.slots.first { it.index == 0 }.energyAllocation)
    }

    @Test
    fun `empty slot keeps the default allocation`() {
        val input = ship(Slot(type = SlotType.WEAPON, index = 0))

        val out = recompute(input)

        assertEquals(Slot.DEFAULT_ALLOCATION, out.slots.first { it.index == 0 }.energyAllocation)
        assertTrue(out.slots.first { it.index == 0 }.enabled)
    }

    @Test
    fun `hull slot is unaffected by energy settings`() {
        val input = ship(
            Slot(type = SlotType.HULL, index = 7),
            Slot(type = SlotType.REACTOR, index = 10).withModule("reactor_mk1"),
        )

        val out = recompute(input)

        assertTrue(out.slots.any { it.type == SlotType.HULL }, "hull slot must survive")
    }
}
