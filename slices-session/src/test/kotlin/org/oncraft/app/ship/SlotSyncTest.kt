package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Синхронизация слотов со сеткой корпуса при загрузке старого сейва.
 *
 * Дефект, который это закрывает: `hull_mk1` перешёл с 7 слотов на 10
 * (4 оружия + 2 двигателя), а сохранённый корабль остался со старой сеткой.
 * В результате слот с типом ENGINE оказывался под индексом, который по новым
 * правилам — WEAPON, и модуль нельзя было поставить или снять.
 */
class SlotSyncTest {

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
            SlotDef(SlotType.REACTOR, 7, 0, 0),
            SlotDef(SlotType.SCANNER, 8, -2, 0),
            SlotDef(SlotType.LOCATOR, 9, 2, 0),
        ),
        image = null,
    )

    private fun oldShip() = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Old Save", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.WEAPON, index = 1, moduleId = "missile_mk1"),
            Slot(type = SlotType.SHIELD, index = 2, moduleId = "shield_mk1"),
            Slot(type = SlotType.ENGINE, index = 3, moduleId = "engine_mk1"),
            Slot(type = SlotType.REACTOR, index = 4),
            Slot(type = SlotType.SCANNER, index = 5, moduleId = "scanner_mk1"),
            Slot(type = SlotType.LOCATOR, index = 6, moduleId = "locator_mk1"),
        ),
    )

    @Test
    fun `old save slots are replaced by current hull grid`() {
        val (fixed, _) = ShipLoadoutService.syncSlotsToHull(
            ship = oldShip(), hull = hullMk1(), inventory = Inventory(), nowMs = 1L,
        )

        assertEquals(10, fixed.slots.size, "hull_mk1 now provides 10 slots")
        assertEquals(
            listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
            fixed.slots.map { it.index },
            "slot indexes must follow the current hull grid",
        )
        assertEquals(
            4, fixed.slots.count { it.type == SlotType.WEAPON },
            "four weapon slots",
        )
        assertEquals(
            2, fixed.slots.count { it.type == SlotType.ENGINE },
            "two engine slots",
        )
    }

    @Test
    fun `modules stay on their own index and mismatched ones return to inventory`() {
        val (fixed, inv) = ShipLoadoutService.syncSlotsToHull(
            ship = oldShip(), hull = hullMk1(), inventory = Inventory(), nowMs = 1L,
        )

        // Старый слот 3 был ENGINE, теперь на его месте WEAPON.
        // Модуль не переезжает в другой слот — он возвращается в инвентарь.
        assertEquals(
            1, inv.totalCount("engine_mk1"),
            "engine lived on an index that is now a WEAPON slot: it goes back to inventory",
        )
        assertEquals(
            0, fixed.slots.filter { it.type == SlotType.ENGINE }.count { it.moduleId != null },
            "no module silently jumps into an ENGINE slot",
        )

        // Слоты, чей тип не изменился, сохраняют свои модули на месте.
        assertEquals("laser_mk1", fixed.slots.first { it.index == 0 }.moduleId)
        assertEquals("missile_mk1", fixed.slots.first { it.index == 1 }.moduleId)
        // В старом сейве щит жил на индексе 2, а там теперь WEAPON —
        // значит и он возвращается в инвентарь, а не переезжает в слот 6.
        assertEquals(1, inv.totalCount("shield_mk1"), "shield index became WEAPON too")
        assertEquals(null, fixed.slots.first { it.index == 6 }.moduleId)
    }

    @Test
    fun `module that no longer fits is returned to inventory`() {
        val crowded = oldShip().copy(
            slots = listOf(
                Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 1, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 2, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 3, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 4, moduleId = "laser_mk1"),
            ),
        )

        val (_, inv) = ShipLoadoutService.syncSlotsToHull(
            ship = crowded, hull = hullMk1(), inventory = Inventory(), nowMs = 7L,
        )

        assertEquals(
            1, inv.totalCount("laser_mk1"),
            "the fifth weapon has no slot and must return to the inventory, not vanish",
        )
    }

    @Test
    fun `already synced ship is left unchanged`() {
        val (once, _) = ShipLoadoutService.syncSlotsToHull(
            ship = oldShip(), hull = hullMk1(), inventory = Inventory(), nowMs = 1L,
        )
        val (twice, inv) = ShipLoadoutService.syncSlotsToHull(
            ship = once, hull = hullMk1(), inventory = Inventory(), nowMs = 2L,
        )

        assertEquals(once.slots.size, twice.slots.size)
        assertTrue(inv.isEmpty, "nothing should overflow on a second pass")
    }

    @Test
    fun `ship without hull is untouched`() {
        val noHull = oldShip().copy(hullId = null)
        val (fixed, inv) = ShipLoadoutService.syncSlotsToHull(
            ship = noHull, hull = null, inventory = Inventory(), nowMs = 1L,
        )

        assertEquals(noHull, fixed)
        assertTrue(inv.isEmpty)
    }
}
