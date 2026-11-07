package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.PlayerStateChangedEvent
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.model.PlayerSource
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ItemTransferServiceTest {
    @Test
    fun `partial stack transfer updates events and saves both players once`() = runBlocking {
        val senderSource = RecordingSource()
        val recipientSource = RecordingSource()
        val senderBus = RecordingBus()
        val recipientBus = RecordingBus()
        val sender = engine("sender", inventory("iron", 5), senderSource, senderBus)
        val recipient = engine("recipient", source = recipientSource, eventBus = recipientBus)

        val result = ItemTransferService().transfer(sender, recipient, "iron", 2)

        assertIs<Result.Success<Unit>>(result)
        assertEquals(3, sender.itemCount("iron"))
        assertEquals(2, recipient.itemCount("iron"))
        assertEquals(1, senderSource.saved.size)
        assertEquals(1, recipientSource.saved.size)
        assertEquals(3, senderSource.saved.single().inventory.totalCount("iron"))
        assertEquals(2, recipientSource.saved.single().inventory.totalCount("iron"))
        assertEquals(1, senderBus.events.count { it is PlayerStateChangedEvent })
        assertEquals(1, recipientBus.events.count { it is PlayerStateChangedEvent })
    }

    @Test
    fun `invalid quantity self transfer and insufficient items do not mutate or save`() = runBlocking {
        val senderSource = RecordingSource()
        val recipientSource = RecordingSource()
        val sender = engine("sender", inventory("iron", 2), senderSource)
        val recipient = engine("recipient", source = recipientSource)
        val service = ItemTransferService()

        val invalid = service.transfer(sender, recipient, "iron", 0)
        val self = service.transfer(sender, sender, "iron", 1)
        val insufficient = service.transfer(sender, recipient, "iron", 3)

        assertIs<Result.Failure>(invalid)
        assertIs<Result.Failure>(self)
        assertIs<Result.Failure>(insufficient)
        assertIs<OnCraftError.InvalidAmount>(invalid.error)
        assertIs<OnCraftError.InsufficientItems>(insufficient.error)
        assertEquals(2, sender.itemCount("iron"))
        assertEquals(0, recipient.itemCount("iron"))
        assertTrue(senderSource.saved.isEmpty())
        assertTrue(recipientSource.saved.isEmpty())
    }

    @Test
    fun `recipient stack overflow is rejected before sender is changed`() = runBlocking {
        val sender = engine("sender", inventory("iron", 2))
        val recipient = engine("recipient", inventory("iron", Int.MAX_VALUE - 1))

        val result = ItemTransferService().transfer(sender, recipient, "iron", 2)

        assertIs<Result.Failure>(result)
        assertIs<OnCraftError.ItemStackOverflow>(result.error)
        assertEquals(2, sender.itemCount("iron"))
        assertEquals(Int.MAX_VALUE - 1, recipient.itemCount("iron"))
    }

    @Test
    fun `recipient failure after sender commit rolls sender back`() = runBlocking {
        lateinit var recipient: PlayerEngine
        var injected = false
        val senderBus = CallbackBus {
            if (!injected && it is PlayerStateChangedEvent) {
                injected = true
                runBlocking { recipient.addItem("iron", Int.MAX_VALUE - 1).getOrThrow() }
            }
        }
        val sender = engine("sender", inventory("iron", 2), eventBus = senderBus)
        recipient = engine("recipient")

        val result = ItemTransferService().transfer(sender, recipient, "iron", 2)

        assertIs<Result.Failure>(result)
        assertTrue(injected)
        assertEquals(2, sender.itemCount("iron"))
        assertEquals(Int.MAX_VALUE - 1, recipient.itemCount("iron"))
    }

    private class RecordingSource : PlayerSource {
        override val id: String = "recording"
        val saved = mutableListOf<PlayerState>()

        override suspend fun load(): Result<PlayerState> = error("Load is not used")

        override suspend fun save(state: PlayerState): Result<Unit> {
            saved += state
            return Result.Success(Unit)
        }
    }

    private abstract class NoopBus : EventBus {
        override fun subscribe(listener: EventListener): () -> Unit = {}
        override fun subscribe(typeName: String, listener: EventListener): () -> Unit = {}
        override fun subscriberCount(): Int = 0
        override fun clear() = Unit
    }

    private class RecordingBus : NoopBus() {
        val events = mutableListOf<GameEvent>()

        override fun publish(event: GameEvent): Result<Unit> {
            events += event
            return Result.Success(Unit)
        }
    }

    private class CallbackBus(private val callback: (GameEvent) -> Unit) : NoopBus() {
        override fun publish(event: GameEvent): Result<Unit> {
            callback(event)
            return Result.Success(Unit)
        }
    }

    private companion object {
        fun inventory(templateId: String, count: Int): Inventory = Inventory.EMPTY.add(
            ItemInstance.stack("$templateId-stack", templateId, count),
        )

        fun engine(
            playerId: String,
            inventory: Inventory = Inventory.EMPTY,
            source: PlayerSource? = null,
            eventBus: EventBus? = null,
        ) = PlayerEngine(
            playerId = playerId,
            initialState = PlayerState.Active(playerId = playerId, inventory = inventory),
            eventBus = eventBus,
            playerSource = source,
        )
    }
}
