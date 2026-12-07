package org.oncraft.app.ship

import kotlinx.coroutines.runBlocking
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PlayerLoadoutEditorTest {
    @Test
    fun `install splits a stack and commits the active ship once`() = runBlocking {
        val fixture = LoadoutFixture(
            inventory = InventoryFixtures.withItems(
                ItemInstance.stack("cargo", "laser_mk1", 3),
            ),
        )
        val before = fixture.current()

        val outcome = fixture.editor.edit(
            ShipEdit.InstallModule(slotIndex = 0, instanceId = "cargo"),
        )

        val player = fixture.assertCommitted(outcome)
        val installedId = player.activeShip!!.slots.first { it.index == 0 }.moduleInstanceId!!
        assertNotEquals("cargo", installedId)
        assertEquals(2, player.inventory.find("cargo")?.count)
        assertEquals(20, player.inventory.find(installedId)?.durability)
        assertTrue(player.inventory.isInstalled(installedId))
        assertEquals(before.version + 1, player.version)
        assertEquals(1, fixture.recalculator.calls)
        assertEquals(1, fixture.source.saves)
        assertEquals(
            before.ships.single { it.id == "ship-other" },
            player.ships.single { it.id == "ship-other" },
        )
        assertEquals(before.activeShipId, player.activeShipId)
    }

    @Test
    fun `invalid install rejects without recalculation commit or state drift`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModule("laser_mk1"),
                SlotFixtures.weapon(1),
            ),
            inventory = InventoryFixtures.withItems(
                ItemInstance.single("incoming", "laser_mk1"),
            ),
        )
        val before = fixture.current()

        val outcome = fixture.editor.edit(
            ShipEdit.InstallModule(slotIndex = 0, instanceId = "incoming"),
        )

        assertEquals(
            "Invalid module install",
            assertIs<LoadoutEditRejection.InvalidEdit>(
                assertIs<LoadoutEditOutcome.Rejected>(outcome).reason,
            ).message,
        )
        listOf(
            ShipEdit.UninstallModule(99) to "Invalid module uninstall",
            ShipEdit.SwapModule(99, "incoming") to "Invalid module swap",
        ).forEach { (command, message) ->
            assertEquals(
                message,
                assertIs<LoadoutEditRejection.InvalidEdit>(
                    assertIs<LoadoutEditOutcome.Rejected>(fixture.editor.edit(command)).reason,
                ).message,
            )
        }
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }

    @Test
    fun `uninstall releases the same durable identity and does not shift neighbors`() = runBlocking {
        val installed = ItemInstance.single("old", "laser_mk1").copy(durability = 7)
        val neighbor = ItemInstance.single("neighbor", "laser_mk1").copy(durability = 9)
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModuleInstance(installed.id, installed.templateId)
                    .withEnabled(false).withAllocation(140),
                SlotFixtures.weapon(1).withModuleInstance(neighbor.id, neighbor.templateId),
            ),
            inventory = Inventory.EMPTY.putInstalled(installed).putInstalled(neighbor),
        )

        val outcome = fixture.editor.edit(ShipEdit.UninstallModule(0))

        val player = fixture.assertCommitted(outcome)
        assertEquals(installed, player.inventory.find(installed.id))
        assertFalse(player.inventory.isInstalled(installed.id))
        assertTrue(player.activeShip!!.slots.first { it.index == 0 }.isEmpty)
        assertEquals(neighbor.id, player.activeShip!!.slots.first { it.index == 1 }.moduleInstanceId)
        assertEquals(1, fixture.recalculator.calls)
    }

    @Test
    fun `same template swap exchanges identities without duplication`() = runBlocking {
        val old = ItemInstance.single("old", "laser_mk1").copy(durability = 7)
        val new = ItemInstance.single("new", "laser_mk1").copy(durability = 12)
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModuleInstance(old.id, old.templateId),
            ),
            inventory = Inventory.EMPTY.putInstalled(old).add(new),
        )

        val player = fixture.assertCommitted(
            fixture.editor.edit(ShipEdit.SwapModule(0, new.id)),
        )

        assertEquals(new.id, player.activeShip!!.slots.single { it.index == 0 }.moduleInstanceId)
        assertEquals(old, player.inventory.find(old.id))
        assertFalse(player.inventory.isInstalled(old.id))
        assertTrue(player.inventory.isInstalled(new.id))
        assertEquals(1, player.inventory.totalCount("laser_mk1"))
        assertEquals(2, player.inventory.slots.size)
    }

    @Test
    fun `move and exchange carry both references and preserve slot energy`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModuleInstance("first", "laser_mk1").withAllocation(150),
                SlotFixtures.weapon(1).withModuleInstance("second", "laser_mk1").withEnabled(false),
            ),
        )

        val player = fixture.assertCommitted(fixture.editor.edit(ShipEdit.MoveModule(0, 1)))

        val first = player.activeShip!!.slots.single { it.index == 0 }
        val second = player.activeShip!!.slots.single { it.index == 1 }
        assertEquals("second", first.moduleInstanceId)
        assertEquals("first", second.moduleInstanceId)
        assertEquals(150, first.energyAllocation)
        assertFalse(second.enabled)
    }

    @Test
    fun `legacy uninstall creates one deterministic item`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(SlotFixtures.weapon(0).withModule("laser_mk1")),
        )

        val player = fixture.assertCommitted(fixture.editor.edit(ShipEdit.UninstallModule(0)))

        assertEquals(1, player.inventory.find("inst-laser_mk1-10")?.count)
        assertTrue(player.activeShip!!.slots.single { it.index == 0 }.isEmpty)
    }

    @Test
    fun `enabled and allocation commands commit changed values`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(SlotFixtures.weapon(0).withModule("laser_mk1")),
        )

        val disabled = fixture.assertCommitted(
            fixture.editor.edit(ShipEdit.SetModuleEnabled(0, false)),
        )
        val allocated = fixture.assertCommitted(
            fixture.editor.edit(ShipEdit.SetEnergyAllocation(0, 150)),
        )

        assertFalse(disabled.activeShip!!.slots.single { it.index == 0 }.enabled)
        assertEquals(150, allocated.activeShip!!.slots.single { it.index == 0 }.energyAllocation)
        assertEquals(2, fixture.recalculator.calls)
        assertEquals(2, fixture.source.saves)
    }

    @Test
    fun `move to empty slot transfers identity and template`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                SlotFixtures.weapon(0).withModuleInstance("first", "laser_mk1"),
                SlotFixtures.weapon(1),
            ),
        )

        val player = fixture.assertCommitted(fixture.editor.edit(ShipEdit.MoveModule(0, 1)))

        assertTrue(player.activeShip!!.slots.single { it.index == 0 }.isEmpty)
        assertEquals("first", player.activeShip!!.slots.single { it.index == 1 }.moduleInstanceId)
        assertEquals("laser_mk1", player.activeShip!!.slots.single { it.index == 1 }.moduleId)
    }
}
