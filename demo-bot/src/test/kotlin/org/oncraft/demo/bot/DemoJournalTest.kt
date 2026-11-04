package org.oncraft.demo.bot

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoJournalTest {
    @TempDir
    lateinit var runDir: Path

    private val mapper = jacksonObjectMapper()

    @Test
    fun `jsonl contains exactly one complete event per line`() {
        DemoJournal(runDir).use { journal ->
            journal.transition(
                stage = DemoStage.FLIGHT,
                message = "moved\nagain",
                tick = 12,
                fields = mapOf("from" to "(1,2)", "to" to "(3,4)"),
            )
        }

        val lines = Files.readAllLines(runDir.resolve("events.jsonl"))
        assertEquals(1, lines.size)
        val event = mapper.readValue(lines.single(), DemoEvent::class.java)
        assertEquals(1, event.sequence)
        assertEquals(12, event.tick)
        assertEquals(DemoStage.FLIGHT, event.stage)
        assertEquals("TRANSITION", event.type)
        assertEquals("moved\nagain", event.message)
        assertEquals(mapOf("from" to "(1,2)", "to" to "(3,4)"), event.fields)
        assertTrue(Files.readString(runDir.resolve("demo.log")).contains("[FLIGHT]"))
    }

    @Test
    fun `command ack and transition retain relevant fields`() {
        DemoJournal(runDir).use { journal ->
            val command = RenderCommand(
                commandId = "bot-000001",
                kind = RenderCommandKind.CHOOSE_DIALOGUE,
                x = 10,
                y = 20,
                slotIndex = 2,
                targetId = "earth",
                sessionId = "session-1",
                choiceId = "choice-1",
                quantity = 1,
            )
            journal.command(DemoStage.DIALOGUE, command, tick = 30)
            journal.acknowledgement(
                DemoStage.DIALOGUE,
                CommandAck(commandId = command.commandId, accepted = false, code = "NO_DIALOGUE", message = "Closed"),
                tick = 31,
            )
            journal.transition(DemoStage.DIALOGUE, "choice", tick = 32, fields = mapOf("speaker" to "Ada"))
        }

        val events = events()
        assertEquals(listOf("COMMAND", "ACK", "TRANSITION"), events.map { it.type })
        assertEquals("bot-000001", events[0].fields["commandId"])
        assertEquals("CHOOSE_DIALOGUE", events[0].fields["kind"])
        assertEquals("10", events[0].fields["x"])
        assertEquals("20", events[0].fields["y"])
        assertEquals("2", events[0].fields["slotIndex"])
        assertEquals("earth", events[0].fields["targetId"])
        assertEquals("session-1", events[0].fields["sessionId"])
        assertEquals("choice-1", events[0].fields["choiceId"])
        assertEquals("1", events[0].fields["quantity"])
        assertEquals("false", events[1].fields["accepted"])
        assertEquals("NO_DIALOGUE", events[1].fields["code"])
        assertEquals("Closed", events[1].fields["message"])
        assertEquals("Ada", events[2].fields["speaker"])
    }

    @Test
    fun `repeated unchanged observation is not logged`() {
        DemoJournal(runDir).use { journal ->
            val observations = StateChangeLogger(journal)
            assertTrue(observations.log(DemoStage.FLIGHT, "player", "100,100", tick = 1))
            assertFalse(observations.log(DemoStage.FLIGHT, "player", "100,100", tick = 2))
            assertTrue(observations.log(DemoStage.FLIGHT, "player", "101,100", tick = 3))
        }

        val events = events()
        assertEquals(2, events.size)
        assertEquals(listOf(1L, 3L), events.map { it.tick })
        assertEquals(listOf("100,100", "101,100"), events.map { it.fields["value"] })
    }

    @Test
    fun `heartbeat is logged only after ninety waiting ticks`() {
        DemoJournal(runDir).use { journal ->
            assertFalse(journal.heartbeat(DemoStage.FLIGHT, "movement", lastHeartbeatTick = 0, tick = 89))
            assertTrue(journal.heartbeat(DemoStage.FLIGHT, "movement", lastHeartbeatTick = 0, tick = 90))
            assertFalse(journal.heartbeat(DemoStage.FLIGHT, "movement", lastHeartbeatTick = 90, tick = 179))
            assertTrue(journal.heartbeat(DemoStage.FLIGHT, "movement", lastHeartbeatTick = 90, tick = 180))
        }

        val events = events()
        assertEquals(listOf("HEARTBEAT", "HEARTBEAT"), events.map { it.type })
        assertEquals(listOf(90L, 180L), events.map { it.tick })
        assertEquals(listOf("90", "90"), events.map { it.fields["waitingTicks"] })
    }

    @Test
    fun `pass and fail are explicit terminal events`() {
        DemoJournal(runDir).use { journal ->
            journal.pass(stages = 6)
            journal.fail(DemoException(DemoStage.COMBAT, "target disappeared"))
        }

        val events = events()
        assertEquals(listOf("PASS", "FAIL"), events.map { it.type })
        assertEquals("6", events[0].fields["stages"])
        assertNull(events[0].stage)
        assertEquals(DemoStage.COMBAT, events[1].stage)
        assertEquals("target disappeared", events[1].message)
        assertEquals("DemoException", events[1].fields["errorType"])
    }

    private fun events(): List<DemoEvent> = Files.readAllLines(runDir.resolve("events.jsonl"))
        .map { mapper.readValue(it, DemoEvent::class.java) }
}
