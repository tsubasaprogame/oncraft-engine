package org.oncraft.app.ship

import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Регрессия: операции лоадаута при одинаковых модулях (баг «модуль не встаёт»).
 *
 * `Inventory.add` сливает совместимые стаки. В `swap` старый модуль сначала
 * добавляется в инвентарь, и если он того же шаблона, что и новый,
 * `reduceInstance(newInstanceId)` уменьшал уже слитый стак — счёт ломался,
 * а `stackActuallyReduced` давал ложный отказ.
 */
class LoadoutDuplicateModuleTest {

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "laser_mk1", name = "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 8, range = 200),
            )
        )
        register(
            ModuleBlueprint(
                id = "laser_mk2", name = "Laser II", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 14, range = 260),
            )
        )
    }

    private fun ship(vararg slots: Slot) = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = slots.toList(),
    )

    private fun weaponSlot(index: Int) = Slot(type = SlotType.WEAPON, index = index)

    @Test
    fun `swap same template keeps counts correct`() {
        // В слоте laser_mk1, в инвентаре ещё два таких же.
        val inv = Inventory().add(ItemInstance.single("inst-a", "laser_mk1").copy(count = 2))
        val before = ship(weaponSlot(0).withModule("laser_mk1"))

        val result = ShipLoadoutService.swap(
            ship = before,
            inventory = inv,
            slotIndex = 0,
            newInstanceId = "inst-a",
            nowMs = 100L,
            modules = modules(),
            dock = DockingContext.InFlight,
        )

        assertNotNull(result, "swapping the same module type must work")
        assertEquals(
            2,
            result.inventory.totalCount("laser_mk1"),
            "2 in inventory - 1 installed + 1 old returned = 2",
        )
        assertEquals("laser_mk1", result.ship.slots.first { it.index == 0 }.moduleId)
    }

    @Test
    fun `install after uninstall works for the same template`() {
        // Сняли модуль — он лёг в инвентарь.
        val withModule = ship(weaponSlot(0).withModule("laser_mk1"))
        val removed = ShipLoadoutService.uninstall(
            ship = withModule,
            inventory = Inventory(),
            slotIndex = 0,
            nowMs = 1L,
            dock = DockingContext.InFlight,
        )
        assertNotNull(removed)

        val instId = removed.inventory.all().first().id
        val reinstalled = ShipLoadoutService.install(
            ship = removed.ship,
            inventory = removed.inventory,
            slotIndex = 0,
            instanceId = instId,
            modules = modules(),
            dock = DockingContext.InFlight,
        )

        assertNotNull(reinstalled, "the module taken out must be installable again")
        assertEquals("laser_mk1", reinstalled.ship.slots.first { it.index == 0 }.moduleId)
        assertEquals(instId, reinstalled.ship.slots.first { it.index == 0 }.moduleInstanceId)
        assertEquals(0, reinstalled.inventory.totalCount("laser_mk1"), "no available cargo after reinstalling")
        assertTrue(reinstalled.inventory.isInstalled(instId))
    }

    @Test
    fun `install from a stack of duplicates reduces by exactly one`() {
        val inv = Inventory().add(ItemInstance.single("inst-stack", "laser_mk1").copy(count = 3))

        val result = ShipLoadoutService.install(
            ship = ship(weaponSlot(0)),
            inventory = inv,
            slotIndex = 0,
            instanceId = "inst-stack",
            modules = modules(),
            dock = DockingContext.InFlight,
        )

        assertNotNull(result)
        assertEquals(2, result.inventory.totalCount("laser_mk1"), "3 - 1 = 2")
        assertEquals("laser_mk1", result.ship.slots.first { it.index == 0 }.moduleId)
    }

    @Test
    fun `swap to a different template keeps both`() {
        val inv = Inventory().add(ItemInstance.single("inst-b", "laser_mk2"))
        val before = ship(weaponSlot(0).withModule("laser_mk1"))

        val result = ShipLoadoutService.swap(
            ship = before,
            inventory = inv,
            slotIndex = 0,
            newInstanceId = "inst-b",
            nowMs = 200L,
            modules = modules(),
            dock = DockingContext.InFlight,
        )

        assertNotNull(result)
        assertEquals("laser_mk2", result.ship.slots.first { it.index == 0 }.moduleId)
        assertEquals(1, result.inventory.totalCount("laser_mk1"), "old module returned")
        assertEquals(0, result.inventory.totalCount("laser_mk2"), "new module consumed")
    }

    @Test
    fun `uninstall fails only when there is genuinely no room`() {
        val full = Inventory().apply {
            var inv = this
            repeat(200) { idx -> inv = inv.add(ItemInstance.single("fill-$idx", "filler")) }
            return@apply
        }
        val roomless = ship(weaponSlot(0).withModule("laser_mk1")).copy(cargoCapacity = 0)

        assertNull(
            LoadoutRules.let {
                ShipLoadoutService.uninstall(
                    ship = roomless,
                    inventory = Inventory(),
                    slotIndex = 0,
                    nowMs = 1L,
                    dock = DockingContext.InFlight,
                )
            },
            "no hull capacity means nowhere to put the module",
        )
    }
}
