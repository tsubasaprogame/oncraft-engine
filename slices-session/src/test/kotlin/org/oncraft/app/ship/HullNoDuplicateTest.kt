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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Снятие, затем установка корпуса — без дублирования предметов.
 *
 * Регрессия из игры: после снятия корпуса и модули, и сам корпус попадали
 * в трюм, а установка нового корпуса прибавляла их **ещё раз**. Игрок видел
 * дубли в инвентаре и не мог переодеться.
 *
 * Причина: `installHull` передавал в пересчёт старый список слотов, который
 * после `removeHull` пуст. Пересчёт считал, что все модули не поместились,
 * и возвращал их как overflow повторно.
 */
class HullNoDuplicateTest {

    private fun hullMk1() = HullBlueprint(
        id = "hull_mk1", name = "Light",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.ENGINE, 1, 0, 1),
            SlotDef(SlotType.HULL, 2, 0, 0),
        ),
        image = null,
    )

    private fun hullMk2() = HullBlueprint(
        id = "hull_mk2", name = "Heavy",
        baseHullHp = 300, baseShieldHp = 150, baseMass = 60, maxMass = 300,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.ENGINE, 2, 0, 1),
            SlotDef(SlotType.HULL, 3, 0, 0),
        ),
        image = null,
    )

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                "laser_mk1", "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 8, range = 200), energyCost = 1,
            )
        )
        register(
            ModuleBlueprint(
                "engine_mk1", "Engine", type = SlotType.ENGINE,
                stats = mapOf("speed" to 1), energyCost = 1,
            )
        )
    }

    private fun shipOnMk1() = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.ENGINE, index = 1, moduleId = "engine_mk1"),
            Slot(type = SlotType.HULL, index = 2, moduleId = "hull_mk1"),
        ),
    )

    private val dock = DockingContext.Docked("earth", DockingKind.STATION)

    @Test
    fun `fitting a hull right after removal does not duplicate items`() {
        val removed = ShipLoadoutService.removeHull(
            ship = shipOnMk1(),
            inventory = Inventory(),
            dock = dock,
            nowMs = 1L,
        )
        assertNotNull(removed)

        val beforeFit = removed.inventory
        val hullBefore = beforeFit.totalCount("hull_mk1")
        val laserBefore = beforeFit.totalCount("laser_mk1")
        val engineBefore = beforeFit.totalCount("engine_mk1")

        val fitted = ShipLoadoutService.installHull(
            ship = removed.ship,
            inventory = beforeFit.add(
                org.oncraft.item.model.ItemInstance.single("bought", "hull_mk2"),
            ),
            hull = hullMk2(),
            dock = dock,
            nowMs = 2L,
            modules = modules(),
        )

        assertNotNull(fitted, "установка корпуса обязана пройти")

        assertEquals(
            hullBefore, fitted.inventory.totalCount("hull_mk1"),
            "старый корпус не должен размножаться",
        )
        assertEquals(
            laserBefore, fitted.inventory.totalCount("laser_mk1"),
            "лазер не должен размножаться",
        )
        assertEquals(
            engineBefore, fitted.inventory.totalCount("engine_mk1"),
            "двигатель не должен размножаться",
        )
    }

    @Test
    fun `empty slot grid after removal gets the new hull grid`() {
        val removed = ShipLoadoutService.removeHull(
            ship = shipOnMk1(),
            inventory = Inventory(),
            dock = dock,
            nowMs = 1L,
        )
        assertNotNull(removed)
        assertTrue(removed.ship.slots.isEmpty(), "без корпуса слотов нет")

        val fitted = ShipLoadoutService.installHull(
            ship = removed.ship,
            inventory = removed.inventory.add(
                org.oncraft.item.model.ItemInstance.single("bought", "hull_mk2"),
            ),
            hull = hullMk2(),
            dock = dock,
            nowMs = 2L,
            modules = modules(),
        )

        assertNotNull(fitted)
        assertEquals(4, fitted.ship.slots.size, "сетка построена по новому корпусу")
        assertEquals("hull_mk2", fitted.ship.hullId)
        assertEquals(300, fitted.ship.maxHullHp)
    }

    @Test
    fun `new hull sits in the centre slot`() {
        val removed = ShipLoadoutService.removeHull(
            ship = shipOnMk1(),
            inventory = Inventory(),
            dock = dock,
            nowMs = 1L,
        )
        assertNotNull(removed)

        val fitted = ShipLoadoutService.installHull(
            ship = removed.ship,
            inventory = removed.inventory.add(
                org.oncraft.item.model.ItemInstance.single("bought", "hull_mk2"),
            ),
            hull = hullMk2(),
            dock = dock,
            nowMs = 2L,
            modules = modules(),
        )

        assertNotNull(fitted)
        val hullSlot = fitted.ship.slots.first { it.type == SlotType.HULL }
        assertEquals("hull_mk2", hullSlot.moduleId, "корпус стоит в центре сетки")
    }
}
