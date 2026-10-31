package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderProtocolError
import kotlin.test.assertEquals

class CommandFeedbackReducerTest {
    @Test
    fun `rejection wins when it arrives before an accepted ack`() {
        val reducer = CommandFeedbackReducer()

        val title = reducer.reduce(listOf(rejected(), accepted()), protocolError = null)

        assertEquals(
            "OnCraft — REJECTED SET_WEAPON_TARGET slot 7 — DOMAIN_REJECTED: invalid",
            title,
        )
    }

    @Test
    fun `rejection wins when it arrives after an accepted ack`() {
        val reducer = CommandFeedbackReducer()

        val title = reducer.reduce(listOf(accepted(), rejected()), protocolError = null)

        assertEquals(
            "OnCraft — REJECTED SET_WEAPON_TARGET slot 7 — DOMAIN_REJECTED: invalid",
            title,
        )
    }

    @Test
    fun `rejection remains visible across a later success`() {
        val reducer = CommandFeedbackReducer()
        val rejectedTitle = reducer.reduce(listOf(rejected()), protocolError = null)

        val laterTitle = reducer.reduce(listOf(accepted()), protocolError = null)

        assertEquals(rejectedTitle, laterTitle)
    }

    @Test
    fun `subsequent user command batch resets the previous rejection`() {
        val reducer = CommandFeedbackReducer()
        reducer.reduce(listOf(rejected()), protocolError = null)

        val resetTitle = reducer.beginCommandBatch()
        val laterTitle = reducer.reduce(listOf(accepted()), protocolError = null)

        assertEquals("OnCraft — external renderer", resetTitle)
        assertEquals("OnCraft — ACK START_TURN", laterTitle)
    }

    @Test
    fun `protocol error has precedence over command feedback`() {
        val reducer = CommandFeedbackReducer()
        val protocolError = RenderProtocolError(code = "BAD_MESSAGE", message = "Malformed")

        val title = reducer.reduce(listOf(accepted(), rejected()), protocolError)

        assertEquals("OnCraft — ERROR BAD_MESSAGE: Malformed", title)
    }

    @Test
    fun `location error keeps precedence until recovery without clearing rejection`() {
        val reducer = CommandFeedbackReducer()
        val protocolError = RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable")
        val errorTitle = "OnCraft — ERROR LOCATION_REFRESH_FAILED: Unavailable"

        val rejectedTitle = reducer.reduce(listOf(rejected()), protocolError = null)
        assertEquals(errorTitle, reducer.reduce(emptyList(), protocolError))
        assertEquals(errorTitle, reducer.reduce(listOf(accepted()), protocolError))
        assertEquals(rejectedTitle, reducer.reduce(emptyList(), protocolError = null))
    }

    @Test
    fun `command batch retains protocol error until snapshot recovery`() {
        val reducer = CommandFeedbackReducer()
        val refreshError = RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable")
        val refreshTitle = "OnCraft — ERROR LOCATION_REFRESH_FAILED: Unavailable"
        assertEquals(refreshTitle, reducer.reduce(emptyList(), refreshError))

        reducer.beginCommandBatch()

        assertEquals(refreshTitle, reducer.reduce(listOf(accepted()), refreshError))
        assertEquals(
            "OnCraft — ERROR BAD_MESSAGE: Malformed",
            reducer.reduce(
                emptyList(),
                RenderProtocolError(code = "BAD_MESSAGE", message = "Malformed"),
            ),
        )
        assertEquals("OnCraft — ACK START_TURN", reducer.reduce(listOf(accepted()), protocolError = null))
    }

    private fun accepted() = RenderCommand(
        commandId = "accepted",
        kind = RenderCommandKind.START_TURN,
    ) to CommandAck(commandId = "accepted", accepted = true)

    private fun rejected() = RenderCommand(
        commandId = "rejected",
        kind = RenderCommandKind.SET_WEAPON_TARGET,
        slotIndex = 7,
        targetId = "npc",
    ) to CommandAck(
        commandId = "rejected",
        accepted = false,
        code = "DOMAIN_REJECTED",
        message = "invalid",
    )
}
