package org.oncraft.app.ship

import kotlinx.coroutines.runBlocking
import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PlayerLoadoutEditorHullTest {
    @Test
    fun `hull replacement releases the exact displaced instance and recalculates once`() = runBlocking {
        val first = ItemInstance.single("first", "laser_mk1").copy(durability = 8)
        val second = ItemInstance.single("second", "laser_mk1").copy(durability = 6)
        val smallHull = HullBlueprint(
            id = "hull_small",
            name = "Small",
            baseHullHp = 100,
            baseShieldHp = 20,
            providesSlots = listOf(
                SlotDef(SlotType.WEAPON, 0, 0, 0),
                SlotDef(SlotType.HULL, 7, 0, 0),
            ),
        )
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModuleInstance(first.id, first.templateId)
                    .withEnabled(false).withAllocation(130),
                SlotFixtures.weapon(1).withModuleInstance(second.id, second.templateId),
            ),
            inventory = Inventory.EMPTY.putInstalled(first).putInstalled(second)
                .add(ItemInstance.single("new-hull", smallHull.id)),
            additionalHulls = listOf(smallHull),
        )

        val outcome = fixture.editor.edit(
            ShipEdit.InstallHull("new-hull"),
            DockingContext.Docked("station", DockingKind.STATION),
        )

        val player = fixture.assertCommitted(outcome)
        assertEquals("hull_small", player.activeShip!!.hullId)
        assertEquals(first.id, player.activeShip!!.slots.single { it.index == 0 }.moduleInstanceId)
        assertFalse(player.activeShip!!.slots.single { it.index == 0 }.enabled)
        assertEquals(130, player.activeShip!!.slots.single { it.index == 0 }.energyAllocation)
        assertEquals(second, player.inventory.find(second.id))
        assertFalse(player.inventory.isInstalled(second.id))
        assertTrue(player.inventory.isInstalled(first.id))
        assertEquals(null, player.inventory.find("new-hull"))
        assertEquals(1, player.inventory.totalCount("hull_mk1"))
        assertEquals(1, fixture.recalculator.calls)
        assertEquals(1, fixture.source.saves)
    }

    @Test
    fun `hull removal returns modules and performs one no-hull derivation`() = runBlocking {
        val installed = ItemInstance.single("installed", "laser_mk1").copy(durability = 4)
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModuleInstance(installed.id, installed.templateId),
            ),
            inventory = Inventory.EMPTY.putInstalled(installed),
        )

        val player = fixture.assertCommitted(
            fixture.editor.edit(
                ShipEdit.RemoveHull,
                DockingContext.Docked("station", DockingKind.STATION),
            ),
        )

        assertEquals(null, player.activeShip!!.hullId)
        assertTrue(player.activeShip!!.slots.isEmpty())
        assertEquals(installed, player.inventory.find(installed.id))
        assertEquals(1, player.inventory.totalCount("hull_mk1"))
        assertEquals(0, player.activeShip!!.maxHullHp)
        assertEquals(0, player.activeShip!!.maxShieldHp)
        assertEquals(0, player.activeShip!!.hullHp)
        assertEquals(0, player.activeShip!!.shieldHp)
        assertEquals(0, player.activeShip!!.speed)
        assertEquals(0, player.activeShip!!.mass)
        assertEquals(0.0f, player.activeShip!!.massFactor)
        assertEquals(1, fixture.recalculator.calls)
    }

    @Test
    fun `slot sync rebuilds the grid and releases mismatched instance once`() = runBlocking {
        val installed = ItemInstance.single("misplaced", "laser_mk1").copy(durability = 5)
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                Slot(
                    type = SlotType.WEAPON,
                    index = 2,
                    moduleId = installed.templateId,
                    moduleInstanceId = installed.id,
                ),
            ),
            inventory = Inventory.EMPTY.putInstalled(installed),
        )

        val player = fixture.assertCommitted(fixture.editor.edit(ShipEdit.SyncSlotsWithHull))

        assertEquals(4, player.activeShip!!.slots.size)
        assertTrue(player.activeShip!!.slots.single { it.index == 2 }.isEmpty)
        assertEquals(SlotType.ENGINE, player.activeShip!!.slots.single { it.index == 2 }.type)
        assertEquals(installed, player.inventory.find(installed.id))
        assertFalse(player.inventory.isInstalled(installed.id))
        assertEquals(1, fixture.recalculator.calls)
        assertEquals(1, fixture.source.saves)
    }

    @Test
    fun `hull edit in flight is rejected without work`() = runBlocking {
        val fixture = LoadoutFixture(
            inventory = InventoryFixtures.withItems(ItemInstance.single("h", "hull_mk1")),
        )
        val before = fixture.current()

        val outcome = fixture.editor.edit(ShipEdit.InstallHull("h"))

        assertIs<LoadoutEditOutcome.Rejected>(outcome)
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }
}
