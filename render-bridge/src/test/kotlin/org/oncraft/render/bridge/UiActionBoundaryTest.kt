package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind

class UiActionBoundaryTest {
    @Test
    fun `ui action is rejected without boundary`() = runBlocking {
        val gate = CommandGate()
        val ack = gate.submit(
            RenderCommand(
                commandId = "ui-1",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "open-inventory",
                uiActionPayload = "slot:3",
            ),
        )
        assertFalse(ack!!.accepted)
        assertEquals("UNSUPPORTED_COMMAND", ack.code)
    }

    @Test
    fun `ui action is queued when boundary exists`() = runBlocking {
        val gate = CommandGate(uiActionBoundary = UiActionBoundary { Result.Success(Unit) })
        val pending = gate.submit(
            RenderCommand(
                commandId = "ui-2",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "open-inventory",
                uiActionPayload = "slot:3",
            ),
        )
        assertNull(pending)
    }

    @Test
    fun `ui action without id is rejected`() = runBlocking {
        val gate = CommandGate(uiActionBoundary = UiActionBoundary { Result.Success(Unit) })
        val ack = gate.submit(
            RenderCommand(
                commandId = "ui-3",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = " ",
            ),
        )
        assertFalse(ack!!.accepted)
        assertEquals("INVALID_UI_ACTION_ID", ack.code)
    }

    @Test
    fun `dispatching boundary rejects unknown ui action`() = runBlocking {
        val boundary = DispatchingUiActionBoundary()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-4",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "unknown-action",
            ),
        )
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ValidationError)
        assertEquals("Unknown UI action: unknown-action", error.message)
    }

    @Test
    fun `dispatching boundary routes known ui action`() = runBlocking {
        val seen = mutableListOf<String>()
        val boundary = DispatchingUiActionBoundary(
            mapOf("open-inventory" to { command, _ ->
                seen += command.uiActionId.orEmpty()
                Result.Success(Unit)
            }),
        )
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-5",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "open-inventory",
                uiActionPayload = "slot:3",
            ),
        )
        assertTrue(result is Result.Success)
        assertEquals(listOf("open-inventory"), seen)
    }

    @Test
    fun `default boundary accepts ping`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-6",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "ping",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts noop`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-7",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "noop",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts dismiss`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-8",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "dismiss",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts back`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-9",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "back",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts confirm`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-10",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "confirm",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts close`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-11",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "close",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts open`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(
            RenderCommand(
                commandId = "ui-12",
                kind = RenderCommandKind.UI_ACTION,
                uiActionId = "open",
            ),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts next and prev`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        assertTrue(boundary.dispatch(RenderCommand(commandId = "ui-13", kind = RenderCommandKind.UI_ACTION, uiActionId = "next")) is Result.Success)
        assertTrue(boundary.dispatch(RenderCommand(commandId = "ui-14", kind = RenderCommandKind.UI_ACTION, uiActionId = "prev")) is Result.Success)
    }

    @Test
    fun `default boundary accepts refresh`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-15", kind = RenderCommandKind.UI_ACTION, uiActionId = "refresh"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts select`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-16", kind = RenderCommandKind.UI_ACTION, uiActionId = "select"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts cancel`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-17", kind = RenderCommandKind.UI_ACTION, uiActionId = "cancel"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts toggle`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-18", kind = RenderCommandKind.UI_ACTION, uiActionId = "toggle"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts submit`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-19", kind = RenderCommandKind.UI_ACTION, uiActionId = "submit"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts help`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-20", kind = RenderCommandKind.UI_ACTION, uiActionId = "help"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts apply`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults()
        val result = boundary.dispatch(RenderCommand(commandId = "ui-21", kind = RenderCommandKind.UI_ACTION, uiActionId = "apply"))
        assertTrue(result is Result.Success)
    }

    @Test
    fun `default boundary accepts extra handlers`() = runBlocking {
        val boundary = DispatchingUiActionBoundary.withDefaults(
            mapOf("custom" to { _, _ -> Result.Success(Unit) }),
        )
        val result = boundary.dispatch(RenderCommand(commandId = "ui-22", kind = RenderCommandKind.UI_ACTION, uiActionId = "custom"))
        assertTrue(result is Result.Success)
    }
}
