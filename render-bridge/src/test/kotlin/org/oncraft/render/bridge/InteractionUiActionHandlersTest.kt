package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind

class InteractionUiActionHandlersTest {

    private data class Call(val command: RenderCommand, val tick: Long)

    @Test
    fun `start hub dialogue maps to interaction dispatch`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }
        val result = handlers.getValue("start-hub-dialogue")(RenderCommand(commandId = "ui-1", kind = RenderCommandKind.UI_ACTION, uiActionId = "start-hub-dialogue"), 0L)
        assertTrue(result is Result.Success)
        assertEquals(1, calls.size)
        assertEquals(RenderCommandKind.START_HUB_DIALOGUE, calls[0].command.kind)
        assertEquals(0L, calls[0].tick)
    }

    @Test
    fun `close dialogue requires session id payload`() = runBlocking {
        val handlers = interactionUiActionHandlers { _, _ -> Result.Success(Unit) }
        val result = handlers.getValue("close-dialogue")(RenderCommand(commandId = "ui-2", kind = RenderCommandKind.UI_ACTION, uiActionId = "close-dialogue", uiActionPayload = " "), 0L)
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ValidationError)
        assertEquals("close-dialogue requires sessionId payload", error.message)
    }

    @Test
    fun `close dialogue dispatches with session id`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }
        val result = handlers.getValue("close-dialogue")(RenderCommand(commandId = "ui-3", kind = RenderCommandKind.UI_ACTION, uiActionId = "close-dialogue", uiActionPayload = "s-42"), 0L)
        assertTrue(result is Result.Success)
        assertEquals(RenderCommandKind.CLOSE_DIALOGUE, calls.single().command.kind)
        assertEquals("s-42", calls.single().command.sessionId)
    }

    @Test
    fun `choose dialogue requires session and choice payload`() = runBlocking {
        val handlers = interactionUiActionHandlers { _, _ -> Result.Success(Unit) }
        val missingChoice = handlers.getValue("choose-dialogue")(RenderCommand(commandId = "ui-4", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-dialogue", uiActionPayload = "s-42"), 0L)
        val missingSession = handlers.getValue("choose-dialogue")(RenderCommand(commandId = "ui-5", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-dialogue", uiActionPayload = "|c1"), 0L)
        assertEquals("choose-dialogue requires 'sessionId|choiceId' payload", ((missingChoice as Result.Failure).error as OnCraftError.ValidationError).message)
        assertEquals("choose-dialogue requires 'sessionId|choiceId' payload", ((missingSession as Result.Failure).error as OnCraftError.ValidationError).message)
    }

    @Test
    fun `choose dialogue dispatches parsed ids`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }
        val result = handlers.getValue("choose-dialogue")(RenderCommand(commandId = "ui-6", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-dialogue", uiActionPayload = "s-42|c-7"), 0L)
        assertTrue(result is Result.Success)
        assertEquals(RenderCommandKind.CHOOSE_DIALOGUE, calls.single().command.kind)
        assertEquals("s-42", calls.single().command.sessionId)
        assertEquals("c-7", calls.single().command.choiceId)
    }

    @Test
    fun `refuel and accept activity map to interaction commands`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }

        val refuel = handlers.getValue("refuel")(RenderCommand(commandId = "ui-7", kind = RenderCommandKind.UI_ACTION, uiActionId = "refuel"), 77L)
        val missing = handlers.getValue("accept-activity")(RenderCommand(commandId = "ui-8", kind = RenderCommandKind.UI_ACTION, uiActionId = "accept-activity"), 0L)
        val accept = handlers.getValue("accept-activity")(RenderCommand(commandId = "ui-9", kind = RenderCommandKind.UI_ACTION, uiActionId = "accept-activity", uiActionPayload = "act-1"), 0L)

        assertTrue(refuel is Result.Success)
        assertTrue(missing is Result.Failure)
        assertTrue(accept is Result.Success)
        assertEquals(RenderCommandKind.REFUEL, calls[0].command.kind)
        assertEquals(77L, calls[0].tick)
        assertEquals(RenderCommandKind.ACCEPT_ACTIVITY, calls[1].command.kind)
        assertEquals("act-1", calls[1].command.targetId)
    }

    @Test
    fun `turn in activity requires id and dispatches`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }

        val missing = handlers.getValue("turn-in-activity")(RenderCommand(commandId = "ui-10", kind = RenderCommandKind.UI_ACTION, uiActionId = "turn-in-activity"), 0L)
        val turnIn = handlers.getValue("turn-in-activity")(RenderCommand(commandId = "ui-11", kind = RenderCommandKind.UI_ACTION, uiActionId = "turn-in-activity", uiActionPayload = "act-2"), 0L)

        assertTrue(missing is Result.Failure)
        assertTrue(turnIn is Result.Success)
        assertEquals(RenderCommandKind.TURN_IN_ACTIVITY, calls.single().command.kind)
        assertEquals("act-2", calls.single().command.targetId)
    }

    @Test
    fun `choose activity requires activity and choice ids`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }

        val missing = handlers.getValue("choose-activity")(RenderCommand(commandId = "ui-12", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-activity", uiActionPayload = "act-2"), 0L)
        val chosen = handlers.getValue("choose-activity")(RenderCommand(commandId = "ui-13", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-activity", uiActionPayload = "act-2|choice-a"), 0L)

        assertTrue(missing is Result.Failure)
        assertTrue(chosen is Result.Success)
        assertEquals(RenderCommandKind.CHOOSE_ACTIVITY, calls.single().command.kind)
        assertEquals("act-2", calls.single().command.targetId)
        assertEquals("choice-a", calls.single().command.choiceId)
    }

    @Test
    fun `buy and sell market require ids and positive quantity`() = runBlocking {
        val calls = mutableListOf<Call>()
        val handlers = interactionUiActionHandlers { command, tick -> calls += Call(command, tick); Result.Success(Unit) }

        val badBuy = handlers.getValue("buy-market-item")(RenderCommand(commandId = "ui-14", kind = RenderCommandKind.UI_ACTION, uiActionId = "buy-market-item", uiActionPayload = "iron"), 0L)
        val zeroBuy = handlers.getValue("buy-market-item")(RenderCommand(commandId = "ui-14b", kind = RenderCommandKind.UI_ACTION, uiActionId = "buy-market-item", uiActionPayload = "iron|0"), 0L)
        val buy = handlers.getValue("buy-market-item")(RenderCommand(commandId = "ui-15", kind = RenderCommandKind.UI_ACTION, uiActionId = "buy-market-item", uiActionPayload = "iron|3"), 55L)
        val badSell = handlers.getValue("sell-market-item")(RenderCommand(commandId = "ui-16", kind = RenderCommandKind.UI_ACTION, uiActionId = "sell-market-item", uiActionPayload = "inst-1|x"), 0L)
        val negativeSell = handlers.getValue("sell-market-item")(RenderCommand(commandId = "ui-16b", kind = RenderCommandKind.UI_ACTION, uiActionId = "sell-market-item", uiActionPayload = "inst-1|-1"), 0L)
        val sell = handlers.getValue("sell-market-item")(RenderCommand(commandId = "ui-17", kind = RenderCommandKind.UI_ACTION, uiActionId = "sell-market-item", uiActionPayload = "inst-1|2"), 77L)

        assertTrue(badBuy is Result.Failure)
        assertTrue(zeroBuy is Result.Failure)
        assertTrue(buy is Result.Success)
        assertTrue(badSell is Result.Failure)
        assertTrue(negativeSell is Result.Failure)
        assertTrue(sell is Result.Success)
        assertEquals(RenderCommandKind.BUY_MARKET_ITEM, calls[0].command.kind)
        assertEquals("iron", calls[0].command.targetId)
        assertEquals(3, calls[0].command.quantity)
        assertEquals(55L, calls[0].tick)
        assertEquals(RenderCommandKind.SELL_MARKET_ITEM, calls[1].command.kind)
        assertEquals("inst-1", calls[1].command.targetId)
        assertEquals(2, calls[1].command.quantity)
        assertEquals(77L, calls[1].tick)
    }
}
