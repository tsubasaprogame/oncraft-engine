package org.oncraft.app.ship

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.player.engine.ActiveUpdate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class PlayerLoadoutEditorTransactionTest {
    @Test
    fun `unlock deducts credits and opens slot in one commit`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                Slot(type = SlotType.WEAPON, index = 0, locked = true, unlockCost = 500),
            ),
            credits = 1000,
        )

        val player = fixture.assertCommitted(fixture.editor.edit(ShipEdit.UnlockSlot(0)))

        assertEquals(500L, player.credits)
        assertFalse(player.activeShip!!.slots.single { it.index == 0 }.locked)
        assertEquals(null, player.activeShip!!.slots.single { it.index == 0 }.unlockCost)
        assertEquals(8L, player.version)
        assertEquals(1, fixture.recalculator.calls)
        assertEquals(1, fixture.source.saves)
    }

    @Test
    fun `insufficient credits reject the entire unlock`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                Slot(type = SlotType.WEAPON, index = 0, locked = true, unlockCost = 500),
            ),
            credits = 100,
        )
        val before = fixture.current()

        val outcome = fixture.editor.edit(ShipEdit.UnlockSlot(0))

        val rejection = assertIs<LoadoutEditRejection.InsufficientCredits>(
            assertIs<LoadoutEditOutcome.Rejected>(outcome).reason,
        )
        assertEquals(500L, rejection.cost)
        assertEquals(100L, rejection.available)
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }

    @Test
    fun `negative unlock cost rejects without changing state or doing work`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                Slot(type = SlotType.WEAPON, index = 0, locked = true, unlockCost = -500),
            ),
            credits = 100,
        )
        val before = fixture.current()

        val outcome = fixture.editor.edit(ShipEdit.UnlockSlot(0))

        assertIs<LoadoutEditRejection.InvalidEdit>(
            assertIs<LoadoutEditOutcome.Rejected>(outcome).reason,
        )
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }

    @Test
    fun `zero cost unlock remains valid and commits once`() = runBlocking {
        val fixture = LoadoutFixture(
            ship = LoadoutFixtures.ship(
                Slot(type = SlotType.WEAPON, index = 0, locked = true, unlockCost = 0),
            ),
            credits = 100,
        )

        val player = fixture.assertCommitted(fixture.editor.edit(ShipEdit.UnlockSlot(0)))

        assertEquals(100L, player.credits)
        assertFalse(player.activeShip!!.slots.single { it.index == 0 }.locked)
        assertEquals(1, fixture.recalculator.calls)
        assertEquals(1, fixture.source.saves)
    }

    @Test
    fun `unchanged commands do not recalculate or commit`() = runBlocking {
        val fixture = LoadoutFixture(ship = LoadoutFixtures.shipWithModule())
        val before = fixture.current()

        val disabled = fixture.editor.edit(ShipEdit.SetModuleEnabled(0, true))
        val allocated = fixture.editor.edit(ShipEdit.SetEnergyAllocation(0, 100))
        val unlocked = fixture.editor.edit(ShipEdit.UnlockSlot(0))
        val synced = fixture.editor.edit(ShipEdit.SyncSlotsWithHull)

        assertIs<LoadoutEditOutcome.Unchanged>(disabled)
        assertIs<LoadoutEditOutcome.Unchanged>(allocated)
        assertIs<LoadoutEditOutcome.Unchanged>(unlocked)
        assertIs<LoadoutEditOutcome.Unchanged>(synced)
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }

    @Test
    fun `recalculation failure does not commit a partial edit`() = runBlocking {
        val fixture = LoadoutFixture(
            inventory = InventoryFixtures.withItems(
                org.oncraft.item.model.ItemInstance.single("new", "laser_mk1"),
            ),
        )
        val before = fixture.current()
        fixture.recalculator.failure = RuntimeException("boom")

        val outcome = fixture.editor.edit(ShipEdit.InstallModule(0, "new"))

        assertIs<LoadoutEditOutcome.Failed>(outcome)
        assertEquals(before, fixture.current())
        assertEquals(1, fixture.recalculator.calls)
        assertEquals(0, fixture.source.saves)
    }

    @Test
    fun `concurrent unrelated updates survive loadout edits`() = runBlocking {
        val fixture = LoadoutFixture(ship = LoadoutFixtures.shipWithModule())

        coroutineScope {
            repeat(20) { index ->
                launch { fixture.editor.edit(ShipEdit.SetModuleEnabled(0, false)) }
                launch {
                    fixture.engine.updateActiveOutcome { player ->
                        ActiveUpdate.Commit(
                            player.copy(flags = player.flags + "flag-$index"),
                            Unit,
                        )
                    }
                }
            }
        }

        val player = fixture.current()
        assertEquals((0 until 20).map { "flag-$it" }.toSet(), player.flags)
        assertFalse(player.activeShip!!.slots.single { it.index == 0 }.enabled)
    }

    @Test
    fun `missing active ship is rejected without work`() = runBlocking {
        val fixture = LoadoutFixture()
        fixture.engine.restore(
            fixture.current().copy(ship = null, ships = emptyList(), activeShipId = null),
        ).getOrThrow()
        val before = fixture.current()
        val savesBefore = fixture.source.saves

        val outcome = fixture.editor.edit(ShipEdit.SyncSlotsWithHull)

        assertEquals(
            LoadoutEditRejection.NoActiveShip,
            assertIs<LoadoutEditOutcome.Rejected>(outcome).reason,
        )
        assertEquals(before, fixture.current())
        assertEquals(0, fixture.recalculator.calls)
        assertEquals(savesBefore, fixture.source.saves)
    }
}
