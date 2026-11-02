package org.oncraft.app.ship

import kotlinx.coroutines.runBlocking
import org.oncraft.item.model.ItemInstance
import kotlin.test.Test
import kotlin.test.assertEquals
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

        assertIs<LoadoutEditRejection.InvalidEdit>(
            assertIs<LoadoutEditOutcome.Rejected>(outcome).reason,
        )
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }
}
