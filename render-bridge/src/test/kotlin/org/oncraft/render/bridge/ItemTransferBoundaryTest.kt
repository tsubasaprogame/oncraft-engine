package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.RenderCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ItemTransferBoundaryTest {
    @Test
    fun `connected recipient receives transfer and remains listed`() = runBlocking {
        val sender = player("sender")
        sender.addItem("iron", 5).getOrThrow()
        val recipient = player("recipient", "Получатель")
        val transfers = ItemTransferBoundary(sender)
        transfers.register(recipient)

        val result = transfers.transfer(command("recipient"))

        assertTrue(result is Result.Success)
        assertEquals(3, sender.itemCount("iron"))
        assertEquals(2, recipient.itemCount("iron"))
        assertEquals(listOf("recipient"), transfers.recipients().map { it.playerId })
        assertEquals(listOf("Получатель"), transfers.recipients().map { it.name })
    }

    @Test
    fun `unknown and disconnected recipients are rejected without item mutation`() = runBlocking {
        val sender = player("sender")
        sender.addItem("iron", 5).getOrThrow()
        val recipient = player("recipient")
        val transfers = ItemTransferBoundary(sender)

        val unknown = transfers.transfer(command("unknown"))
        transfers.register(recipient)
        transfers.unregister("recipient")
        val disconnected = transfers.transfer(command("recipient"))

        assertTrue(unknown is Result.Failure)
        assertTrue(disconnected is Result.Failure)
        assertEquals(5, sender.itemCount("iron"))
        assertEquals(0, recipient.itemCount("iron"))
        assertTrue(transfers.recipients().isEmpty())
    }

    @Test
    fun `local player cannot register as own recipient`() {
        val sender = player("sender")
        val transfers = ItemTransferBoundary(sender)

        kotlin.test.assertFailsWith<IllegalArgumentException> { transfers.register(sender) }
    }

    private fun command(recipient: String) = RenderCommand(
        commandId = "transfer-$recipient",
        kind = org.oncraft.render.api.RenderCommandKind.CLOSE_DIALOGUE,
        targetId = recipient,
        choiceId = "iron",
        quantity = 2,
    )

    private fun player(playerId: String, name: String = playerId) = PlayerEngine(
        playerId = playerId,
        initialState = PlayerState.Active(
            playerId = playerId,
            name = name,
            inventory = Inventory.EMPTY.add(ItemInstance.stack("old-iron", "old_iron", 1)),
        ),
    )
}
