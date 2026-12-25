package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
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
}
