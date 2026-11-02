package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InstanceLinkedLoadoutTest {
    private val docked = DockingContext.Docked("station", DockingKind.STATION)
    private val modules = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "laser_mk1",
                name = "Laser",
                type = SlotType.WEAPON,
                hp = 20,
                weaponSpec = WeaponSpec(damage = 5, range = 100),
            ),
        )
    }

    private fun weapon(index: Int, instanceId: String? = null) = Slot(
        type = SlotType.WEAPON,
        index = index,
        moduleId = if (instanceId == null) null else "laser_mk1",
        moduleInstanceId = instanceId,
    )

    private fun ship(vararg slots: Slot) = ShipInstance(
        id = "ship-1",
        templateId = "starter_ship",
        name = "Ship",
        hullId = "hull_mk1",
        hullHp = 100,
        maxHullHp = 100,
        cargoCapacity = 100,
        slots = slots.toList(),
    )

    @Test
    fun `install splits stack and reserves one durable instance`() {
        val inventory = Inventory.EMPTY.add(ItemInstance.stack("cargo", "laser_mk1", 3))

        val result = ShipLoadoutService.install(
            ship = ship(weapon(0)),
            inventory = inventory,
            slotIndex = 0,
            instanceId = "cargo",
            modules = modules,
            dock = docked,
            nowMs = 10L,
        )

        assertNotNull(result)
        val installedId = result.ship.slots.single().moduleInstanceId
        assertNotNull(installedId)
        assertNotEquals("cargo", installedId)
        assertEquals("laser_mk1", result.ship.slots.single().moduleId)
        assertEquals(2, result.inventory.find("cargo")?.count)
        assertEquals(1, result.inventory.find(installedId)?.count)
        assertEquals(20, result.inventory.find(installedId)?.durability)
        assertTrue(result.inventory.isInstalled(installedId))
        assertEquals(2, result.inventory.totalCount("laser_mk1"))
    }

    @Test
    fun `uninstall releases the same identity and durability`() {
        val installed = ItemInstance.single("laser-instance", "laser_mk1").copy(durability = 7)
        val result = ShipLoadoutService.uninstall(
            ship = ship(weapon(0, installed.id)),
            inventory = Inventory.EMPTY.putInstalled(installed),
            slotIndex = 0,
            nowMs = 20L,
            dock = docked,
        )

        assertNotNull(result)
        assertEquals(installed, result.inventory.find(installed.id))
        assertFalse(result.inventory.isInstalled(installed.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertEquals(1, result.inventory.slots.size)
        assertTrue(result.ship.slots.single().isEmpty)
    }

    @Test
    fun `swap releases old and reserves new without duplication`() {
        val old = ItemInstance.single("old", "laser_mk1").copy(durability = 7)
        val new = ItemInstance.single("new", "laser_mk1").copy(durability = 12)
        val result = ShipLoadoutService.swap(
            ship = ship(weapon(0, old.id)),
            inventory = Inventory.EMPTY.putInstalled(old).add(new),
            slotIndex = 0,
            newInstanceId = new.id,
            nowMs = 30L,
            modules = modules,
            dock = docked,
        )

        assertNotNull(result)
        assertEquals(new.id, result.ship.slots.single().moduleInstanceId)
        assertEquals(old, result.inventory.find(old.id))
        assertEquals(new, result.inventory.find(new.id))
        assertFalse(result.inventory.isInstalled(old.id))
        assertTrue(result.inventory.isInstalled(new.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertEquals(2, result.inventory.slots.size)
    }

    @Test
    fun `swap initializes null durability from incoming blueprint`() {
        val incoming = ItemInstance.single("new-null", "laser_mk1")
        val result = ShipLoadoutService.swap(
            ship = ship(weapon(0).withModule("laser_mk1")),
            inventory = Inventory.EMPTY.add(incoming),
            slotIndex = 0,
            newInstanceId = incoming.id,
            nowMs = 35L,
            dock = docked,
            modules = modules,
        )

        assertNotNull(result)
        assertEquals(incoming.id, result.ship.slots.single().moduleInstanceId)
        assertEquals(20, result.inventory.find(incoming.id)?.durability)
        assertTrue(result.inventory.isInstalled(incoming.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertEquals(2, result.inventory.slots.size)
    }

    @Test
    fun `move and exchange carry both instance and template references`() {
        val moved = ShipLoadoutService.moveModule(
            ship = ship(weapon(0, "first"), weapon(1)),
            fromIndex = 0,
            toIndex = 1,
            dock = docked,
        )
        assertNotNull(moved)
        assertEquals("first", moved.slots.first { it.index == 1 }.moduleInstanceId)
        assertEquals("laser_mk1", moved.slots.first { it.index == 1 }.moduleId)
        assertTrue(moved.slots.first { it.index == 0 }.isEmpty)

        val exchanged = ShipLoadoutService.moveModule(
            ship = ship(weapon(0, "first"), weapon(1, "second")),
            fromIndex = 0,
            toIndex = 1,
            dock = docked,
        )
        assertNotNull(exchanged)
        assertEquals("second", exchanged.slots.first { it.index == 0 }.moduleInstanceId)
        assertEquals("first", exchanged.slots.first { it.index == 1 }.moduleInstanceId)
    }

    @Test
    fun `remove hull releases installed modules instead of adding replacements`() {
        val installed = ItemInstance.single("laser-instance", "laser_mk1").copy(durability = 4)
        val result = ShipLoadoutService.removeHull(
            ship = ship(
                weapon(0, installed.id),
                Slot(type = SlotType.HULL, index = 1, moduleId = "hull_mk1"),
            ),
            inventory = Inventory.EMPTY.putInstalled(installed),
            dock = docked,
            nowMs = 40L,
        )

        assertNotNull(result)
        assertEquals(installed, result.inventory.find(installed.id))
        assertFalse(result.inventory.isInstalled(installed.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
    }

    @Test
    fun `hull overflow releases the exact displaced instance`() {
        val first = ItemInstance.single("first", "laser_mk1").copy(durability = 8)
        val second = ItemInstance.single("second", "laser_mk1").copy(durability = 6)
        val smallerHull = HullBlueprint(
            id = "hull_mk2",
            name = "Small",
            baseHullHp = 100,
            providesSlots = listOf(
                SlotDef(SlotType.WEAPON, 0, 0, 0),
                SlotDef(SlotType.HULL, 2, 0, 0),
            ),
        )
        val result = ShipLoadoutService.installHull(
            ship = ship(
                weapon(0, first.id),
                weapon(1, second.id),
                Slot(type = SlotType.HULL, index = 2, moduleId = "hull_mk1"),
            ),
            inventory = Inventory.EMPTY.putInstalled(first).putInstalled(second)
                .add(ItemInstance.single("new-hull", smallerHull.id)),
            hull = smallerHull,
            dock = docked,
            nowMs = 50L,
            modules = modules,
        )

        assertNotNull(result)
        assertEquals(first.id, result.ship.slots.first { it.index == 0 }.moduleInstanceId)
        assertEquals(second, result.inventory.find(second.id))
        assertFalse(result.inventory.isInstalled(second.id))
        assertTrue(result.inventory.isInstalled(first.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertEquals(2, result.inventory.slots.values.count { it.templateId == "laser_mk1" })
    }

    @Test
    fun `remove hull releases instance-only module`() {
        val installed = ItemInstance.single("instance-only", "laser_mk1").copy(durability = 4)
        val result = ShipLoadoutService.removeHull(
            ship = ship(
                weapon(0, installed.id).copy(moduleId = null),
                Slot(type = SlotType.HULL, index = 1, moduleId = "hull_mk1"),
            ),
            inventory = Inventory.EMPTY.putInstalled(installed),
            dock = docked,
            nowMs = 60L,
        )

        assertNotNull(result)
        assertEquals(installed, result.inventory.find(installed.id))
        assertFalse(result.inventory.isInstalled(installed.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertEquals(1, result.inventory.slots.values.count { it.templateId == "laser_mk1" })
    }

    @Test
    fun `install hull keeps fitting instance-only module and releases displaced one`() {
        val first = ItemInstance.single("first-only", "laser_mk1").copy(durability = 8)
        val second = ItemInstance.single("second-only", "laser_mk1").copy(durability = 6)
        val smallerHull = HullBlueprint(
            id = "hull_mk2",
            name = "Small",
            baseHullHp = 100,
            providesSlots = listOf(
                SlotDef(SlotType.WEAPON, 0, 0, 0),
                SlotDef(SlotType.HULL, 2, 0, 0),
            ),
        )
        val result = ShipLoadoutService.installHull(
            ship = ship(
                weapon(0, first.id).copy(moduleId = null),
                weapon(1, second.id).copy(moduleId = null),
                Slot(type = SlotType.HULL, index = 2, moduleId = "hull_mk1"),
            ),
            inventory = Inventory.EMPTY.putInstalled(first).putInstalled(second)
                .add(ItemInstance.single("new-hull", smallerHull.id)),
            hull = smallerHull,
            dock = docked,
            nowMs = 70L,
            modules = modules,
        )

        assertNotNull(result)
        val retained = result.ship.slots.first { it.index == 0 }
        assertEquals(first.id, retained.moduleInstanceId)
        assertEquals("laser_mk1", retained.moduleId)
        assertTrue(result.inventory.isInstalled(first.id))
        assertEquals(second, result.inventory.find(second.id))
        assertFalse(result.inventory.isInstalled(second.id))
        assertEquals(1, result.inventory.totalCount("laser_mk1"))
        assertEquals(2, result.inventory.slots.values.count { it.templateId == "laser_mk1" })
    }

    @Test
    fun `sync hull overflow releases instance-only module`() {
        val installed = ItemInstance.single("sync-only", "laser_mk1").copy(durability = 5)
        val hull = HullBlueprint(
            id = "hull_mk1",
            name = "Small",
            baseHullHp = 100,
            providesSlots = listOf(
                SlotDef(SlotType.WEAPON, 0, 0, 0),
                SlotDef(SlotType.HULL, 2, 0, 0),
            ),
        )

        val (fixed, inventory) = ShipLoadoutService.syncSlotsToHull(
            ship = ship(
                weapon(1, installed.id).copy(moduleId = null),
                Slot(type = SlotType.HULL, index = 2, moduleId = "hull_mk1"),
            ),
            hull = hull,
            inventory = Inventory.EMPTY.putInstalled(installed),
            nowMs = 80L,
        )

        assertTrue(fixed.slots.first { it.index == 0 }.isEmpty)
        assertEquals(installed, inventory.find(installed.id))
        assertFalse(inventory.isInstalled(installed.id))
        assertEquals(1, inventory.totalCount("laser_mk1"))
        assertEquals(1, inventory.slots.size)
    }
}
