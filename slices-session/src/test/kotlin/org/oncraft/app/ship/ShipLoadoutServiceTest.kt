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
 * INVENTORY-ROADMAP шаг 2: доменные операции над слотами.
 *
 * Раньше install/uninstall/swap/move/unlock были четырьмя копиями в UI-callback'ах
 * `Main.kt`. Тесты фиксируют поведение, которое было перенесено 1-в-1,
 * включая отказы: UI просто ничего не делал, когда операция невалидна.
 */
class ShipLoadoutServiceTest {

    private val DOCKED = DockingContext.Docked("loc", DockingKind.STATION)

    private fun module(id: String, type: SlotType, mass: Int = 1) = ModuleBlueprint(
        id = id,
        name = id,
        type = type,
        mass = mass,
        weaponSpec = if (type == SlotType.WEAPON) WeaponSpec(damage = 5, range = 100) else null,
    )

    private fun registry() = ModuleRegistry().apply {
        register(module("laser_mk1", SlotType.WEAPON))
        register(module("shield_mk1", SlotType.SHIELD))
        register(module("engine_mk1", SlotType.ENGINE))
    }

    private fun ship(vararg slots: Slot) = ShipInstance(
        id = "ship1", templateId = "tpl", name = "Ship",
        // Решение 2026-10-21: без корпуса лоадаут править нельзя и корабль не летает,
        // поэтому фикстура всегда с корпусом и ненулевой скоростью.
        hullId = "hull_mk1",
        hullHp = 100, maxHullHp = 100, shieldHp = 50, maxShieldHp = 50,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 5,
        slots = slots.toList(),
    )

    private fun weaponSlot(index: Int) = Slot(type = SlotType.WEAPON, index = index)

    // --- install ---

    @Test
    fun `install moves module from inventory into slot`() {
        val inv = Inventory().add(ItemInstance.single("inst-1", "laser_mk1"))
        val result = ShipLoadoutService.install(
            ship = ship(weaponSlot(0)),
            inventory = inv,
            slotIndex = 0,
            instanceId = "inst-1",
            modules = registry(),
            dock = DOCKED,
        )

        assertNotNull(result, "valid install must succeed")
        assertEquals("laser_mk1", result.ship.slots.single().moduleId)
        assertNotNull(result.ship.slots.single().moduleId)
        assertTrue(
            result.inventory.totalCount("laser_mk1") == 0,
            "stack of 1 must be consumed",
        )
    }

    @Test
    fun `install keeps remaining stack when count above one`() {
        val inv = Inventory().add(ItemInstance.single("inst-1", "laser_mk1").copy(count = 3))
        val result = ShipLoadoutService.install(
            ship = ship(weaponSlot(0)), inventory = inv,
            slotIndex = 0, instanceId = "inst-1", modules = registry(),
            dock = DOCKED,
        )

        assertNotNull(result)
        assertEquals(2, result.inventory.totalCount("laser_mk1"), "reduce by exactly one")
    }

    @Test
    fun `install rejected when slot occupied`() {
        val inv = Inventory().add(ItemInstance.single("inst-2", "laser_mk1"))
        val result = ShipLoadoutService.install(
            ship = ship(weaponSlot(0).withModule("laser_mk1")), inventory = inv,
            slotIndex = 0, instanceId = "inst-2", modules = registry(),
            dock = DOCKED,
        )

        assertNull(result, "occupied slot must reject install")
    }

    @Test
    fun `install rejected when slot locked`() {
        val inv = Inventory().add(ItemInstance.single("inst-1", "laser_mk1"))
        val result = ShipLoadoutService.install(
            ship = ship(Slot(type = SlotType.WEAPON, index = 0, locked = true)), inventory = inv,
            slotIndex = 0, instanceId = "inst-1", modules = registry(),
            dock = DOCKED,
        )

        assertNull(result)
    }

    @Test
    fun `install rejected when module type does not match slot type`() {
        val inv = Inventory().add(ItemInstance.single("inst-1", "shield_mk1"))
        val result = ShipLoadoutService.install(
            ship = ship(weaponSlot(0)), inventory = inv,
            slotIndex = 0, instanceId = "inst-1", modules = registry(),
            dock = DOCKED,
        )

        assertNull(result, "shield must not go into a weapon slot")
    }

    @Test
    fun `install rejected for unknown instance`() {
        val result = ShipLoadoutService.install(
            ship = ship(weaponSlot(0)), inventory = Inventory(),
            slotIndex = 0, instanceId = "does-not-exist", modules = registry(),
            dock = DOCKED,
        )

        assertNull(result)
    }

    // --- uninstall ---

    @Test
    fun `uninstall returns module to inventory`() {
        val result = ShipLoadoutService.uninstall(
            ship = ship(weaponSlot(0).withModule("laser_mk1")),
            inventory = Inventory(),
            slotIndex = 0,
            nowMs = 1000L,
            dock = DOCKED,
        )

        assertNotNull(result)
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertTrue(result.ship.slots.single().isEmpty, "slot must be cleared")
    }

    @Test
    fun `uninstall rejected for empty slot`() {
        val result = ShipLoadoutService.uninstall(
            ship = ship(weaponSlot(0)), inventory = Inventory(),
            slotIndex = 0, nowMs = 1000L,
            dock = DOCKED,
        )

        assertNull(result)
    }

    // --- swap ---

    @Test
    fun `swap replaces module and returns the old one`() {
        val inv = Inventory().add(ItemInstance.single("inst-new", "engine_mk1"))
        val result = ShipLoadoutService.swap(
            ship = ship(weaponSlot(0).withModule("laser_mk1")),
            inventory = inv,
            slotIndex = 0,
            newInstanceId = "inst-new",
            nowMs = 2000L,
            modules = registry(),
            dock = DOCKED,
        )

        assertNotNull(result)
        assertEquals("engine_mk1", result.ship.slots.single().moduleId, "new module installed")
        assertEquals(1, result.inventory.totalCount("laser_mk1"), "old module back in inventory")
        assertEquals(0, result.inventory.totalCount("engine_mk1"), "new module consumed")
    }

    @Test
    fun `swap rejected for empty slot`() {
        val inv = Inventory().add(ItemInstance.single("inst-new", "engine_mk1"))
        val result = ShipLoadoutService.swap(
            ship = ship(weaponSlot(0)), inventory = inv,
            slotIndex = 0, newInstanceId = "inst-new", nowMs = 2000L,
            modules = registry(),
            dock = DOCKED,
        )

        assertNull(result, "swap requires an occupied slot")
    }

    @Test
    fun `swap rejected when new module is missing from inventory`() {
        val result = ShipLoadoutService.swap(
            ship = ship(weaponSlot(0).withModule("laser_mk1")),
            inventory = Inventory(),
            slotIndex = 0, newInstanceId = "missing", nowMs = 2000L,
            modules = registry(),
            dock = DOCKED,
        )

        assertNull(result)
    }

    // --- move ---

    @Test
    fun `move transfers module into empty slot`() {
        val moved = ShipLoadoutService.moveModule(
            ship = ship(
                weaponSlot(0).withModule("laser_mk1"),
                weaponSlot(1),
            ),
            fromIndex = 0,
            toIndex = 1,
            dock = DOCKED,
        )

        assertNotNull(moved)
        assertTrue(moved.slots.first { it.index == 0 }.isEmpty)
        assertEquals("laser_mk1", moved.slots.first { it.index == 1 }.moduleId)
    }

    @Test
    fun `move into occupied slot swaps the two modules`() {
        val moved = ShipLoadoutService.moveModule(
            ship = ship(
                weaponSlot(0).withModule("laser_mk1"),
                weaponSlot(1).withModule("engine_mk1"),
            ),
            fromIndex = 0,
            toIndex = 1,
            dock = DOCKED,
        )

        assertNotNull(moved)
        assertEquals("engine_mk1", moved.slots.first { it.index == 0 }.moduleId)
        assertEquals("laser_mk1", moved.slots.first { it.index == 1 }.moduleId)
    }

    @Test
    fun `move rejected from empty slot`() {
        val moved = ShipLoadoutService.moveModule(
            ship = ship(weaponSlot(0), weaponSlot(1)),
            fromIndex = 0,
            toIndex = 1,
            dock = DOCKED,
        )

        assertNull(moved)
    }

    @Test
    fun `move rejected for unknown slot index`() {
        val moved = ShipLoadoutService.moveModule(
            ship = ship(weaponSlot(0).withModule("laser_mk1")),
            fromIndex = 0,
            toIndex = 42,
            dock = DOCKED,
        )

        assertNull(moved)
    }

    // --- unlock ---

    @Test
    fun `unlock clears locked flag and cost`() {
        val unlocked = ShipLoadoutService.unlockSlot(
            ship = ship(Slot(type = SlotType.WEAPON, index = 0, locked = true, unlockCost = 500)),
            slotIndex = 0,
            dock = DOCKED,
        )

        assertNotNull(unlocked)
        val slot = unlocked.slots.single()
        assertTrue(!slot.locked)
        assertNull(slot.unlockCost)
    }

    @Test
    fun `unlock rejected for already unlocked slot`() {
        val result = ShipLoadoutService.unlockSlot(ship(weaponSlot(0)), slotIndex = 0, dock = DOCKED)
        assertNull(result)
    }
}
