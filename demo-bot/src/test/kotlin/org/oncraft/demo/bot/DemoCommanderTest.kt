package org.oncraft.demo.bot

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DemoCommanderTest {
    @TempDir
    lateinit var runDir: Path

    @Test
    fun `command ids are unique and sequential within run`() {
        val transport = ScriptedTransport()
        DemoJournal(runDir).use { journal ->
            val commander = DemoCommander(transport, journal)
            commander.call(DemoStage.FLIGHT, RenderCommandKind.SET_AUTOPILOT, x = 10, y = 20)
            commander.call(
                DemoStage.COMBAT,
                RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 3,
                targetId = "pirate-1",
                sessionId = "session-1",
                choiceId = "choice-1",
            )
        }

        assertEquals(listOf("bot-000001", "bot-000002"), transport.commands.map { it.commandId })
        assertEquals(RenderCommandKind.SET_AUTOPILOT, transport.commands[0].kind)
        assertEquals(10, transport.commands[0].x)
        assertEquals(20, transport.commands[0].y)
        assertEquals(3, transport.commands[1].slotIndex)
        assertEquals("pirate-1", transport.commands[1].targetId)
        assertEquals("session-1", transport.commands[1].sessionId)
        assertEquals("choice-1", transport.commands[1].choiceId)
    }

    @Test
    fun `market command retains quantity`() {
        val transport = ScriptedTransport()
        DemoJournal(runDir).use { journal ->
            DemoCommander(transport, journal).call(
                DemoStage.MARKET,
                RenderCommandKind.BUY_MARKET_ITEM,
                targetId = "laser_mk1",
                quantity = 1,
            )
        }

        assertEquals(1, transport.commands.single().quantity)
    }

    @Test
    fun `market sale command retains instance and quantity`() {
        val transport = ScriptedTransport()
        DemoJournal(runDir).use { journal ->
            DemoCommander(transport, journal).call(
                DemoStage.MARKET,
                RenderCommandKind.SELL_MARKET_ITEM,
                targetId = "instance-1",
                quantity = 1,
            )
        }

        assertEquals("instance-1", transport.commands.single().targetId)
        assertEquals(1, transport.commands.single().quantity)
    }

    @Test
    fun `accepted acknowledgement is logged and returned`() {
        val transport = ScriptedTransport()
        DemoJournal(runDir).use { journal ->
            val ack = DemoCommander(transport, journal).call(DemoStage.FLIGHT, RenderCommandKind.START_TURN)

            assertEquals("bot-000001", ack.commandId)
            assertTrue(ack.accepted)
        }

        val events = events()
        assertEquals(listOf("COMMAND", "ACK"), events.map { it.type })
        assertEquals("true", events[1].fields["accepted"])
        assertEquals("bot-000001", events[1].fields["commandId"])
    }

    @Test
    fun `rejected command fails immediately with stage and code`() {
        val transport = ScriptedTransport(accepted = false, code = "TARGET_NOT_FOUND", message = "No such ship")
        DemoJournal(runDir).use { journal ->
            val error = assertFailsWith<DemoException> {
                DemoCommander(transport, journal).call(
                    DemoStage.COMBAT,
                    RenderCommandKind.START_COMBAT,
                    targetId = "missing",
                )
            }

            assertEquals(DemoStage.COMBAT, error.stage)
            assertTrue(error.message.orEmpty().contains("COMBAT"))
            assertTrue(error.message.orEmpty().contains("TARGET_NOT_FOUND"))
        }

        assertEquals(1, transport.commands.size)
        val events = events()
        assertEquals(listOf("COMMAND", "ACK", "ERROR"), events.map { it.type })
        assertEquals("TARGET_NOT_FOUND", events.last().fields["code"])
        assertEquals("bot-000001", events.last().fields["commandId"])
    }

    @Test
    fun `rejection without details has a diagnostic fallback`() {
        val transport = ScriptedTransport(accepted = false)
        DemoJournal(runDir).use { journal ->
            val error = assertFailsWith<DemoException> {
                DemoCommander(transport, journal).call(DemoStage.LANDING, RenderCommandKind.REQUEST_LANDING)
            }

            assertTrue(error.message.orEmpty().contains("COMMAND_REJECTED"))
        }

        assertEquals("COMMAND_REJECTED", events().last().fields["code"])
    }

    @Test
    fun `transport failure is logged with command stage and code`() {
        val transport = ScriptedTransport(failure = DemoTransportException("DISCONNECTED", "Connection lost"))
        DemoJournal(runDir).use { journal ->
            val error = assertFailsWith<DemoException> {
                DemoCommander(transport, journal).call(DemoStage.RETURN, RenderCommandKind.TAKEOFF)
            }

            assertEquals(DemoStage.RETURN, error.stage)
            assertTrue(error.message.orEmpty().contains("DISCONNECTED"))
        }

        val last = events().last()
        assertEquals("ERROR", last.type)
        assertEquals("DISCONNECTED", last.fields["code"])
        assertEquals("bot-000001", last.fields["commandId"])
    }

    private fun events(): List<DemoEvent> = Files.readAllLines(runDir.resolve("events.jsonl"))
        .map { jacksonObjectMapper().readValue(it, DemoEvent::class.java) }

    private class ScriptedTransport(
        private val accepted: Boolean = true,
        private val code: String? = null,
        private val message: String? = null,
        private val failure: DemoTransportException? = null,
    ) : DemoTransport {
        val commands = mutableListOf<RenderCommand>()

        override fun latestSnapshot(): RenderSnapshot? = null

        override fun send(command: RenderCommand): CommandAck {
            commands += command
            failure?.let { throw it }
            return CommandAck(commandId = command.commandId, accepted = accepted, code = code, message = message)
        }

        override fun awaitNextSnapshot(afterSequence: Long, timeout: Duration): RenderSnapshot =
            error("No snapshots in command test")

        override fun protocolError(): RenderProtocolError? = null

        override fun close() = Unit
    }
}
