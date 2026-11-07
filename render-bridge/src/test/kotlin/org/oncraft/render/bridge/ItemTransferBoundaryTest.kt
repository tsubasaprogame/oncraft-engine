package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemTransferBoundaryTest {
    @Test
    fun `connected recipient receives one transfer through command gate and completed duplicate is harmless`() = runBlocking {
        val fixture = interactionFixture()
        try {
            fixture.playerEngine.addItem("iron", 5).getOrThrow()
            val recipient = player("recipient", "Получатель")
            val transfers = ItemTransferBoundary(fixture.playerEngine)
            transfers.register(recipient)
            val gate = CommandGate(
                interactionBoundary = fixture.boundary,
                itemTransferBoundary = transfers,
            )
            val command = RenderCommand(
                commandId = "transfer-1",
                kind = RenderCommandKind.TRANSFER_ITEM,
                targetId = "recipient",
                choiceId = "iron",
                quantity = 2,
            )

            assertNull(gate.submit(command))
            val accepted = gate.drain(fixture.flight).single()
            val duplicate = gate.submit(command)

            assertTrue(accepted.accepted, accepted.message)
            assertEquals(accepted, duplicate)
            assertEquals(3, fixture.playerEngine.itemCount("iron"))
            assertEquals(2, recipient.itemCount("iron"))
            assertEquals(listOf("recipient"), transfers.recipients().map { it.playerId })
            assertEquals(listOf("Получатель"), transfers.recipients().map { it.name })
            assertNull(fixture.boundary.refresh())
            assertEquals(3, fixture.boundary.current().inventory.single { it.templateId == "iron" }.count)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `unknown and disconnected recipients are rejected without item mutation`() = runBlocking {
        val fixture = interactionFixture()
        try {
            fixture.playerEngine.addItem("iron", 5).getOrThrow()
            val recipient = player("recipient")
            val transfers = ItemTransferBoundary(fixture.playerEngine)
            val gate = CommandGate(itemTransferBoundary = transfers)
            transfers.register(recipient)
            transfers.unregister("recipient")

            gate.submit(transferCommand("disconnected"))
            val disconnected = gate.drain(fixture.flight).single()
            gate.submit(transferCommand("unknown", targetId = "unknown"))
            val unknown = gate.drain(fixture.flight).single()

            assertFalse(disconnected.accepted)
            assertFalse(unknown.accepted)
            assertEquals("DOMAIN_REJECTED", disconnected.code)
            assertEquals("DOMAIN_REJECTED", unknown.code)
            assertEquals(5, fixture.playerEngine.itemCount("iron"))
            assertEquals(0, recipient.itemCount("iron"))
            assertTrue(transfers.recipients().isEmpty())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `transfer command validates recipient template and quantity`() {
        val gate = CommandGate()
        val missingRecipient = RenderCommand(
            commandId = "missing-recipient",
            kind = RenderCommandKind.TRANSFER_ITEM,
            choiceId = "iron",
            quantity = 1,
        )
        val missingTemplate = RenderCommand(
            commandId = "missing-template",
            kind = RenderCommandKind.TRANSFER_ITEM,
            targetId = "recipient",
            quantity = 1,
        )
        val invalidQuantity = transferCommand("invalid-quantity", quantity = 0)

        assertEquals("INVALID_TARGET_ID", gate.submit(missingRecipient)?.code)
        assertEquals("INVALID_CHOICE_ID", gate.submit(missingTemplate)?.code)
        assertEquals("INVALID_QUANTITY", gate.submit(invalidQuantity)?.code)
    }

    private fun transferCommand(
        commandId: String,
        targetId: String = "recipient",
        quantity: Int = 1,
    ) = RenderCommand(
        commandId = commandId,
        kind = RenderCommandKind.TRANSFER_ITEM,
        targetId = targetId,
        choiceId = "iron",
        quantity = quantity,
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
