package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClientCommandRuntimeTest {
    @Test
    fun `batch sends in order and terminal ack reaches interaction once`() {
        val transport = FakeTransport()
        val interactionAcks = mutableListOf<CommandAck>()
        val runtime = ClientCommandRuntime(transport, interactionAcks::add)
        val commands = listOf(command("first"), command("second"))

        assertNull(runtime.submit(emptyList()))
        assertEquals("OnCraft — external renderer", runtime.submit(commands))
        assertEquals(commands, transport.sent)

        transport.acknowledgements["first"] = CommandAck(commandId = "first", accepted = true)
        assertEquals("OnCraft — ACK START_TURN", runtime.advance(null))
        assertEquals(listOf("first"), interactionAcks.map { it.commandId })

        assertNull(runtime.advance(null))
        assertEquals(listOf("first"), interactionAcks.map { it.commandId })
    }

    @Test
    fun `rejection wins regardless of ack order and resets on next batch`() {
        listOf(listOf("rejected", "accepted"), listOf("accepted", "rejected")).forEach { ids ->
            val transport = FakeTransport()
            val runtime = ClientCommandRuntime(transport, acknowledgeInteraction = {})
            runtime.submit(ids.map(::command))
            transport.acknowledgements["accepted"] = CommandAck(commandId = "accepted", accepted = true)
            transport.acknowledgements["rejected"] = CommandAck(
                commandId = "rejected",
                accepted = false,
                code = "DOMAIN_REJECTED",
                message = "invalid",
            )
            val rejectedTitle = "OnCraft — REJECTED START_TURN — DOMAIN_REJECTED: invalid"

            assertEquals(rejectedTitle, runtime.advance(null))
            assertEquals(rejectedTitle, runtime.advance(null))
            assertEquals("OnCraft — external renderer", runtime.submit(listOf(command("next"))))
            assertNull(runtime.advance(null))
        }
    }

    @Test
    fun `rejection remains visible when success arrives in a later frame`() {
        val transport = FakeTransport()
        val runtime = ClientCommandRuntime(transport, acknowledgeInteraction = {})
        runtime.submit(listOf(command("rejected"), command("accepted")))
        transport.acknowledgements["rejected"] = CommandAck(
            commandId = "rejected",
            accepted = false,
            code = "DOMAIN_REJECTED",
        )
        val rejectedTitle = "OnCraft — REJECTED START_TURN — DOMAIN_REJECTED"
        assertEquals(rejectedTitle, runtime.advance(null))

        transport.acknowledgements["accepted"] = CommandAck(commandId = "accepted", accepted = true)

        assertEquals(rejectedTitle, runtime.advance(null))
    }

    @Test
    fun `bounded pending retention reports eviction and ignores its late ack`() {
        val transport = FakeTransport()
        val interactionAcks = mutableListOf<CommandAck>()
        val runtime = ClientCommandRuntime(transport, interactionAcks::add, pendingRetention = 2)
        runtime.submit(listOf(command("first"), command("second"), command("third")))
        transport.acknowledgements += mapOf(
            "first" to CommandAck(commandId = "first", accepted = true),
            "third" to CommandAck(commandId = "third", accepted = true),
        )

        val overflowTitle = "OnCraft — REJECTED START_TURN — COMMAND_QUEUE_OVERFLOW: Pending command evicted"
        assertEquals(overflowTitle, runtime.advance(null))
        assertEquals(listOf("third"), interactionAcks.map { it.commandId })

        transport.acknowledgements["second"] = CommandAck(commandId = "second", accepted = true)
        assertEquals(overflowTitle, runtime.advance(null))
        assertEquals(listOf("third", "second"), interactionAcks.map { it.commandId })
    }

    @Test
    fun `protocol error wins until recovery and new batch does not clear it`() {
        val transport = FakeTransport()
        val runtime = ClientCommandRuntime(transport, acknowledgeInteraction = {})
        transport.error = RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable")
        val errorTitle = "OnCraft — ERROR LOCATION_REFRESH_FAILED: Unavailable"

        assertEquals(errorTitle, runtime.advance(snapshot()))
        runtime.submit(listOf(command("next")))
        assertEquals(errorTitle, runtime.advance(snapshot()))

        transport.error = null
        transport.acknowledgements["next"] = CommandAck(commandId = "next", accepted = true)
        assertEquals("OnCraft — ACK START_TURN", runtime.advance(null))
        assertEquals("SPACE", runtime.advance(snapshot()))
    }

    private class FakeTransport : ClientCommandTransport {
        val sent = mutableListOf<RenderCommand>()
        val acknowledgements = mutableMapOf<String, CommandAck>()
        var error: RenderProtocolError? = null

        override fun send(command: RenderCommand) {
            sent += command
        }

        override fun ackFor(commandId: String): CommandAck? = acknowledgements[commandId]

        override fun protocolError(): RenderProtocolError? = error
    }

    private fun command(id: String) = RenderCommand(
        commandId = id,
        kind = RenderCommandKind.START_TURN,
    )

    private fun snapshot() = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = emptyList(),
        bodies = emptyList(),
    )
}
