package org.oncraft.demo.bot

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SnapshotWaiterTest {
    @TempDir
    lateinit var runDir: Path

    @Test
    fun `protocol error and disconnect abort waiting`() {
        listOf("BAD_MESSAGE", "DISCONNECTED").forEach { code ->
            val transport = ScriptedTransport(error = RenderProtocolError(code = code, message = "Transport failed"))
            DemoJournal(runDir.resolve(code)).use { journal ->
                val error = assertFailsWith<DemoException> {
                    SnapshotWaiter(transport, journal).await(
                        DemoStage.FLIGHT,
                        "movement",
                        Duration.ofSeconds(5),
                    ) { false }
                }

                assertEquals(DemoStage.FLIGHT, error.stage)
                assertTrue(error.message.orEmpty().contains(code))
            }

            val event = events(runDir.resolve(code)).single()
            assertEquals("ERROR", event.type)
            assertEquals(code, event.fields["code"])
        }
    }

    @Test
    fun `wait returns only snapshot matching predicate`() {
        val transport = ScriptedTransport(
            snapshots = mutableListOf(
                snapshot(sequence = 1, tick = 10, systemId = "sol"),
                snapshot(sequence = 2, tick = 11, systemId = "sol"),
                snapshot(sequence = 3, tick = 12, systemId = "alpha"),
            ),
        )
        DemoJournal(runDir).use { journal ->
            val result = SnapshotWaiter(transport, journal).await(
                DemoStage.FLIGHT,
                "destination",
                Duration.ofMillis(100),
            ) { it.systemId == "alpha" }

            assertEquals(3, result.sequence)
        }

        assertEquals(listOf(0L, 1L, 2L), transport.afterSequences)
        val transitions = events(runDir)
        assertEquals(2, transitions.size)
        assertEquals(listOf(10L, 12L), transitions.map { it.tick })
    }

    @Test
    fun `unchanged state reaches STUCK instead of waiting forever`() {
        val transport = ScriptedTransport(
            snapshots = mutableListOf(snapshot(sequence = 1, tick = 10, systemId = "sol")),
        )
        DemoJournal(runDir).use { journal ->
            val error = assertFailsWith<DemoException> {
                SnapshotWaiter(transport, journal).await(
                    DemoStage.COMBAT,
                    "target damage",
                    Duration.ofMillis(20),
                ) { false }
            }

            assertEquals(DemoStage.COMBAT, error.stage)
            assertTrue(error.message.orEmpty().contains("STUCK"))
            assertTrue(error.message.orEmpty().contains("target damage"))
        }

        val last = events(runDir).last()
        assertEquals("ERROR", last.type)
        assertEquals("STUCK", last.fields["code"])
    }

    @Test
    fun `waiter heartbeat uses game ticks rather than elapsed milliseconds`() {
        val transport = ScriptedTransport(
            snapshots = mutableListOf(
                snapshot(sequence = 1, tick = 1_000, systemId = "sol"),
                snapshot(sequence = 2, tick = 1_089, systemId = "sol"),
                snapshot(sequence = 3, tick = 1_090, systemId = "alpha"),
            ),
        )
        DemoJournal(runDir).use { journal ->
            val result = SnapshotWaiter(transport, journal).await(
                DemoStage.FLIGHT,
                "destination",
                Duration.ofMillis(100),
            ) { it.systemId == "alpha" }

            assertEquals(1_090, result.tick)
        }

        val heartbeat = events(runDir).single { it.type == "HEARTBEAT" }
        assertEquals(1_090, heartbeat.tick)
        assertEquals("90", heartbeat.fields["waitingTicks"])
    }

    @Test
    fun `first observed snapshot establishes heartbeat baseline without logging`() {
        val transport = ScriptedTransport(
            snapshots = mutableListOf(snapshot(sequence = 1, tick = 1_000, systemId = "alpha")),
        )
        DemoJournal(runDir).use { journal ->
            val result = SnapshotWaiter(transport, journal).await(
                DemoStage.FLIGHT,
                "destination",
                Duration.ofMillis(100),
            ) { it.systemId == "alpha" }

            assertEquals(1_000, result.tick)
        }

        assertTrue(events(runDir).none { it.type == "HEARTBEAT" })
    }

    @Test
    fun `matching latest snapshot returns without another wait`() {
        val transport = ScriptedTransport(initialSnapshot = snapshot(sequence = 4, tick = 40, systemId = "alpha"))
        DemoJournal(runDir).use { journal ->
            val result = SnapshotWaiter(transport, journal).await(
                DemoStage.FLIGHT,
                "destination",
                Duration.ZERO,
            ) { it.systemId == "alpha" }

            assertEquals(4, result.sequence)
        }

        assertEquals(emptyList(), transport.afterSequences)
    }

    @Test
    fun `non matching latest snapshot establishes the sequence boundary`() {
        val transport = ScriptedTransport(
            initialSnapshot = snapshot(sequence = 4, tick = 40, systemId = "sol"),
            snapshots = mutableListOf(snapshot(sequence = 5, tick = 41, systemId = "alpha")),
        )
        DemoJournal(runDir).use { journal ->
            val result = SnapshotWaiter(transport, journal).await(
                DemoStage.FLIGHT,
                "destination",
                Duration.ofMillis(100),
            ) { it.systemId == "alpha" }

            assertEquals(5, result.sequence)
        }

        assertEquals(listOf(4L), transport.afterSequences)
    }

    @Test
    fun `transport exception during snapshot wait aborts immediately`() {
        val transport = ScriptedTransport(awaitFailure = DemoTransportException("DISCONNECTED", "Connection lost"))
        DemoJournal(runDir).use { journal ->
            val error = assertFailsWith<DemoException> {
                SnapshotWaiter(transport, journal).await(
                    DemoStage.RETURN,
                    "space",
                    Duration.ofSeconds(1),
                ) { false }
            }

            assertEquals(DemoStage.RETURN, error.stage)
            assertEquals("[RETURN] Waiting for space aborted: [DISCONNECTED] Connection lost", error.message)
        }

        val event = events(runDir).single { it.type == "ERROR" }
        assertEquals("DISCONNECTED", event.fields["code"])
    }

    @Test
    fun `invalid and exhausted deadlines fail without waiting`() {
        DemoJournal(runDir).use { journal ->
            val waiter = SnapshotWaiter(ScriptedTransport(), journal)
            assertFailsWith<IllegalArgumentException> {
                waiter.await(DemoStage.FLIGHT, "movement", Duration.ofMillis(-1)) { false }
            }
            val stuck = assertFailsWith<DemoException> {
                waiter.await(DemoStage.FLIGHT, "movement", Duration.ZERO) { false }
            }
            assertTrue(stuck.message.orEmpty().contains("STUCK"))
        }
    }

    private fun events(dir: Path): List<DemoEvent> = Files.readAllLines(dir.resolve("events.jsonl"))
        .map { jacksonObjectMapper().readValue(it, DemoEvent::class.java) }

    private fun snapshot(sequence: Long, tick: Long, systemId: String) = RenderSnapshot(
        sequence = sequence,
        tick = tick,
        systemId = systemId,
        worldPhase = RenderWorldPhase.PLANNING,
        ships = emptyList(),
        bodies = emptyList(),
    )

    private class ScriptedTransport(
        private val snapshots: MutableList<RenderSnapshot> = mutableListOf(),
        private val error: RenderProtocolError? = null,
        initialSnapshot: RenderSnapshot? = null,
        private val awaitFailure: DemoTransportException? = null,
    ) : DemoTransport {
        val afterSequences = mutableListOf<Long>()
        private var latest: RenderSnapshot? = initialSnapshot

        override fun latestSnapshot(): RenderSnapshot? = latest

        override fun send(command: RenderCommand): CommandAck = error("No commands in waiter test")

        override fun awaitNextSnapshot(afterSequence: Long, timeout: Duration): RenderSnapshot {
            afterSequences += afterSequence
            protocolError()?.let { throw DemoTransportException(it.code, it.message) }
            awaitFailure?.let { throw it }
            val next = snapshots.removeFirstOrNull()
            if (next != null) {
                latest = next
                return next
            }
            Thread.sleep(timeout.toMillis().coerceAtLeast(1))
            throw DemoTransportException("SNAPSHOT_TIMEOUT", "No newer snapshot")
        }

        override fun protocolError(): RenderProtocolError? = error

        override fun close() = Unit
    }
}
