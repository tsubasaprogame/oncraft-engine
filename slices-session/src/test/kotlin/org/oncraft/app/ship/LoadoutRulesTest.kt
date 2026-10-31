package org.oncraft.app.ship

import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Правила лоадаута и инвентаря (решение 2026-10-21).
 *
 *  - менять лоадаут только на станции / планете / луне;
 *  - без корпуса нельзя летать и вместимость инвентаря 0;
 *  - при скорости 0 нельзя летать (нужен двигатель);
 *  - инвентарь локации бесконечный, у каждой локации свой;
 *  - перенос работает в обе стороны.
 */
class LoadoutRulesTest {

    private fun ship(
        hullId: String? = "hull_mk1",
        speed: Int = 1,
        cargoCapacity: Int = 200,
    ) = ShipInstance(
        id = "s1", templateId = "tpl", name = "Ship", hullId = hullId,
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = cargoCapacity, speed = speed,
    )

    private fun docked(kind: DockingKind = DockingKind.STATION) =
        DockingContext.Docked(locationId = "loc_1", kind = kind)

    private fun item(id: String, templateId: String = "laser_mk1", count: Int = 1) =
        ItemInstance.single(id, templateId).copy(count = count)

    // --- место для правки лоадаута ---

    @Test
    fun `loadout can be edited at station planet and moon`() {
        val s = ship()
        assertTrue(LoadoutRules.canEditLoadout(docked(DockingKind.STATION), s))
        assertTrue(LoadoutRules.canEditLoadout(docked(DockingKind.PLANET), s))
        assertTrue(LoadoutRules.canEditLoadout(docked(DockingKind.MOON), s))
    }

    @Test
    fun `loadout can be edited in flight`() {
        // Решение 2026-10-21: модули меняются где угодно, включая космос.
        // В полёте запрещена только замена корпуса.
        assertNull(LoadoutRules.editBlockReason(DockingContext.InFlight, ship()))
        assertTrue(LoadoutRules.canEditLoadout(DockingContext.InFlight, ship()))
    }

    @Test
    fun `hull can be changed only at a station planet or moon`() {
        assertNull(LoadoutRules.hullChangeBlockReason(docked(DockingKind.STATION)))
        assertNull(LoadoutRules.hullChangeBlockReason(docked(DockingKind.PLANET)))
        assertNull(LoadoutRules.hullChangeBlockReason(docked(DockingKind.MOON)))
        assertNotNull(
            LoadoutRules.hullChangeBlockReason(DockingContext.InFlight),
            "hull rebuilds the slot grid, so it is dock-only",
        )
        assertFalse(LoadoutRules.canChangeHull(DockingContext.InFlight))
    }

    @Test
    fun `speed zero does not block module installation`() {
        // Наоборот: при скорости 0 игрок как раз ставит двигатель.
        assertNull(LoadoutRules.editBlockReason(docked(), ship(speed = 0)))
    }

    @Test
    fun `loadout cannot be edited without hull`() {
        assertFalse(LoadoutRules.canEditLoadout(docked(), ship(hullId = null)))
    }

    // --- лётность ---

    @Test
    fun `ship without hull cannot fly`() {
        val reason = LoadoutRules.flightBlockReason(ship(hullId = null))
        assertNotNull(reason, "no hull must block flight")
        assertFalse(LoadoutRules.canFly(ship(hullId = null)))
    }

    @Test
    fun `ship with zero speed cannot fly`() {
        val reason = LoadoutRules.flightBlockReason(ship(speed = 0))
        assertNotNull(reason, "speed 0 means no engine installed")
        assertFalse(LoadoutRules.canFly(ship(speed = 0)))
    }

    @Test
    fun `ship with hull and engine can fly`() {
        assertNull(LoadoutRules.flightBlockReason(ship(speed = 1)))
        assertTrue(LoadoutRules.canFly(ship(speed = 1)))
    }

    // --- вместимость ---

    @Test
    fun `ship capacity comes from hull and is zero without one`() {
        assertEquals(200, LoadoutRules.shipCapacity(ship()))
        assertEquals(0, LoadoutRules.shipCapacity(ship(hullId = null)), "no hull - no inventory")
    }

    @Test
    fun `no room in ship without hull`() {
        assertFalse(LoadoutRules.hasRoomInShip(ship(hullId = null), Inventory(), 1))
    }

    @Test
    fun `room respects cargo capacity`() {
        val s = ship(cargoCapacity = 10)
        val twoItems = Inventory().add(item("a")).add(item("b"))

        assertTrue(LoadoutRules.hasRoomInShip(s, twoItems, 8), "2 used + 8 = 10 is fine")
        assertFalse(LoadoutRules.hasRoomInShip(s, twoItems, 9), "2 used + 9 > 10")
    }

    // --- перенос между инвентарями ---

    @Test
    fun `transfer from location to ship`() {
        val location = Inventory().add(item("loc-item"))
        val result = LoadoutRules.transferToShip(
            ship = ship(), shipInventory = Inventory(), locationInventory = location,
            instanceId = "loc-item", nowMs = 1000L,
        )

        assertNotNull(result)
        val (shipInv, locInv) = result
        assertEquals(1, shipInv.totalCount("laser_mk1"), "item moved to ship")
        assertEquals(0, locInv.totalCount("laser_mk1"), "item removed from location")
    }

    @Test
    fun `transfer to ship rejected when ship is full`() {
        val location = Inventory().add(item("loc-item"))
        val fullShip = ship(cargoCapacity = 1)
        val result = LoadoutRules.transferToShip(
            ship = fullShip,
            shipInventory = Inventory().add(item("already")),
            locationInventory = location,
            instanceId = "loc-item",
            nowMs = 1000L,
        )

        assertNull(result, "no room - transfer must not happen")
    }

    @Test
    fun `transfer from ship to location works and location is unlimited`() {
        val shipInv = Inventory().add(item("ship-item"))
        var location = Inventory()
        // Кладём 50 штук — инвентарь локации не ограничен.
        repeat(50) { idx ->
            location = location.add(item("loc-$idx"))
        }

        val result = LoadoutRules.transferToLocation(
            shipInventory = shipInv, locationInventory = location,
            instanceId = "ship-item", nowMs = 2000L,
        )

        assertNotNull(result)
        val (newShip, newLoc) = result
        assertEquals(0, newShip.totalCount("laser_mk1"), "ship no longer holds it")
        assertEquals(
            51, newLoc.totalCount("laser_mk1"),
            "location keeps everything: 50 + transferred 1 (stacks merge)",
        )
    }

    @Test
    fun `transfer moves whole stack when count matches`() {
        val location = Inventory().add(item("stack", count = 3))
        val result = LoadoutRules.transferToShip(
            ship = ship(), shipInventory = Inventory(), locationInventory = location,
            instanceId = "stack", count = 3, nowMs = 3000L,
        )

        assertNotNull(result)
        assertEquals(3, result.first.totalCount("laser_mk1"))
        assertTrue(result.second.isEmpty)
    }

    @Test
    fun `transfer more than available is rejected`() {
        val location = Inventory().add(item("stack", count = 2))
        val result = LoadoutRules.transferToShip(
            ship = ship(), shipInventory = Inventory(), locationInventory = location,
            instanceId = "stack", count = 5, nowMs = 3000L,
        )

        assertNull(result)
    }

    @Test
    fun `installed items cannot be transferred in either direction`() {
        val installed = Inventory.EMPTY.putInstalled(item("installed"))
        assertNull(
            LoadoutRules.transferToLocation(
                shipInventory = installed,
                locationInventory = Inventory.EMPTY,
                instanceId = "installed",
                nowMs = 1L,
            ),
        )
        assertNull(
            LoadoutRules.transferToShip(
                ship = ship(),
                shipInventory = Inventory.EMPTY,
                locationInventory = installed,
                instanceId = "installed",
                nowMs = 1L,
            ),
        )
    }

    @Test
    fun `transfer of missing item is rejected`() {
        assertNull(
            LoadoutRules.transferToShip(
                ship = ship(), shipInventory = Inventory(), locationInventory = Inventory(),
                instanceId = "nope", nowMs = 1L,
            )
        )
        assertNull(
            LoadoutRules.transferToLocation(
                shipInventory = Inventory(), locationInventory = Inventory(),
                instanceId = "nope", nowMs = 1L,
            )
        )
    }
}
