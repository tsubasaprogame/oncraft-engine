package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Корпус как слот в центре корабля (решение 2026-10-21).
 *
 * Раньше центральный гекс был REACTOR и выглядел пустым. Теперь там HULL-слот,
 * который всегда занят корпусом корабля. Снять его можно только в доке:
 * без корпуса пропадает сетка слотов, поэтому модули возвращаются в инвентарь.
 */
class HullSlotTest {

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "laser_mk1", name = "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 8, range = 200),
            )
        )
        register(ModuleBlueprint("engine_mk1", "Engine", type = SlotType.ENGINE))
        register(ModuleBlueprint("shield_mk1", "Shield", type = SlotType.SHIELD))
    }

    private fun hullMk1() = HullBlueprint(
        id = "hull_mk1", name = "Light",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.WEAPON, 2, -1, -1),
            SlotDef(SlotType.WEAPON, 3, 1, -1),
            SlotDef(SlotType.ENGINE, 4, -1, 1),
            SlotDef(SlotType.ENGINE, 5, 1, 1),
            SlotDef(SlotType.SHIELD, 6, 0, -1),
            SlotDef(SlotType.HULL, 7, 0, 0),
            SlotDef(SlotType.SCANNER, 8, -2, 0),
            SlotDef(SlotType.LOCATOR, 9, 2, 0),
        ),
        image = null,
    )

    private fun ship() = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.ENGINE, index = 4, moduleId = "engine_mk1"),
            Slot(type = SlotType.HULL, index = 7, moduleId = "hull_mk1"),
        ),
    )

    @Test
    fun `hull slot survives recompute and carries the hull id`() {
        val recomputed = ShipStatsRecomputer.recompute(
            ship = ship(),
            newSlots = ship().slots,
            modules = modules(),
            baseTemplate = null,
            hull = hullMk1(),
        )

        val hullSlot = recomputed.slots.firstOrNull { it.type == SlotType.HULL }
        assertNotNull(hullSlot, "the centre hex must remain a HULL slot after recompute")
        assertEquals("hull_mk1", hullSlot.moduleId, "the hull slot is always occupied by the hull")
        assertEquals(0, hullSlot.x)
        assertEquals(0, hullSlot.y)
    }

    @Test
    fun `hull slot does not affect stat calculation`() {
        val recomputed = ShipStatsRecomputer.recompute(
            ship = ship(),
            newSlots = ship().slots,
            modules = modules(),
            baseTemplate = null,
            hull = hullMk1(),
        )

        assertEquals(200, recomputed.maxHullHp, "hp comes from the hull blueprint")
        assertEquals(100, recomputed.maxShieldHp, "shield comes from the hull blueprint")
    }

    @Test
    fun `removing hull clears stats and returns every module to inventory`() {
        val result = ShipLoadoutService.removeHull(
            ship = ship(),
            inventory = Inventory(),
            dock = DockingContext.Docked("station_1", DockingKind.STATION),
            nowMs = 100L,
        )

        assertNotNull(result, "hull can be removed at a station")
        assertNull(result.ship.hullId, "no hull after removal")
        assertEquals(0, result.ship.maxHullHp, "no hull - no HP")
        assertEquals(0, result.ship.maxShieldHp, "no hull - no shield")
        assertEquals(0, result.ship.speed, "no hull - cannot move")
        assertTrue(result.ship.slots.isEmpty(), "no hull - no slots")

        assertEquals(1, result.inventory.totalCount("laser_mk1"), "weapon returned")
        assertEquals(1, result.inventory.totalCount("engine_mk1"), "engine returned")
        assertEquals(1, result.inventory.totalCount("hull_mk1"), "hull itself became an item")
    }

    @Test
    fun `hull cannot be removed in flight`() {
        val result = ShipLoadoutService.removeHull(
            ship = ship(),
            inventory = Inventory(),
            dock = DockingContext.InFlight,
            nowMs = 100L,
        )

        assertNull(result, "hull rebuilds the slot grid, so it is dock-only")
    }

    @Test
    fun `modules can still be swapped in flight`() {
        // Правило: модули — где угодно, корпус — только в доке.
        assertTrue(
            LoadoutRules.canEditLoadout(DockingContext.InFlight, ship()),
            "module edits need no docking",
        )
        assertFalse(
            LoadoutRules.canChangeHull(DockingContext.InFlight),
            "hull edits do need docking",
        )
    }

    @Test
    fun `installing a hull gives slots and stats back`() {
        val stripped = ship().copy(
            hullId = null, slots = emptyList(),
            maxHullHp = 0, maxShieldHp = 0, speed = 0, cargoCapacity = 0,
        )

        val result = ShipLoadoutService.installHull(
            ship = stripped,
            // Корпус обязан лежать в трюме — installHull забирает его оттуда.
            inventory = Inventory().add(
                org.oncraft.item.model.ItemInstance.single("hull", "hull_mk1"),
            ),
            hull = hullMk1(),
            dock = DockingContext.Docked("station_1", DockingKind.STATION),
            nowMs = 200L,
            modules = modules(),
        )

        assertNotNull(result)
        assertEquals("hull_mk1", result.ship.hullId)
        assertEquals(200, result.ship.maxHullHp)
        assertEquals(100, result.ship.maxShieldHp)
        assertEquals(10, result.ship.slots.size, "full grid restored")
        assertNotNull(
            result.ship.slots.firstOrNull { it.type == SlotType.HULL },
            "centre hex is the hull again",
        )
    }

    @Test
    fun `installing a hull in flight is refused`() {
        val stripped = ship().copy(hullId = null, slots = emptyList())

        assertNull(
            ShipLoadoutService.installHull(
                ship = stripped,
                inventory = Inventory(),
                hull = hullMk1(),
                dock = DockingContext.InFlight,
                nowMs = 200L,
                modules = modules(),
            )
        )
    }
}
