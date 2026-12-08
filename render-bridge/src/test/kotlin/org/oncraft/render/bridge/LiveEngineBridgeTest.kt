package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.app.slices.session.GameLoop
import org.oncraft.app.slices.session.engine.LiveGameEngine
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.replay.save.AutoSaveService
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Headless parity for the live bridge: no TCP server is started, only the
 * transport-facing `CommandGate`/`BridgeRuntime` boundary is exercised.
 */
class LiveEngineBridgeTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `engine path matches legacy tick snapshots state and replay log`() {
        val legacy = BridgeHarness(session(), timeScale = 1.7)
        val engineHarness = BridgeHarness(session(), timeScale = 1.7)
        val engine = LiveGameEngine.create(engineHarness.host)
        try {
            runBlocking { engine.start() }
            repeat(FRAMES) { frame ->
                val command = SCRIPT[frame]
                legacy.frame { command?.let(legacy::submit) }
                engineHarness.frame { command?.let(engineHarness::submit) }
            }
            runBlocking { engine.shutdown() }

            assertEquals(legacy.ticks, engineHarness.ticks, "tick sequence changed")
            assertEquals(legacy.snapshots, engineHarness.snapshots, "snapshot sequence changed")
            assertEquals(legacy.submitResults, engineHarness.submitResults)
            assertEquals(legacy.session.state, engineHarness.session.state, "system state diverged")
            assertEquals(legacy.session.gameTime, engineHarness.session.gameTime)
            assertEquals(
                legacy.session.commandLog.snapshot(),
                engineHarness.session.commandLog.snapshot(),
                "replay command log diverged",
            )

            val av = AutoSaveService(tempDir)
            assertEquals(
                av.toJson(legacy.session.state),
                av.toJson(engineHarness.session.state),
                "serialized save state diverged",
            )
            assertTrue(legacy.snapshots.isNotEmpty(), "scenario must publish snapshots")
            assertTrue(
                legacy.submitResults.any { it != null },
                "scenario must exercise the completed-duplicate ACK path",
            )
        } finally {
            legacy.close()
            engineHarness.close()
        }
    }

    @Test
    fun `duplicate command id is applied once and keeps its ack`() {
        val harness = BridgeHarness(session(), timeScale = 1.0)
        val engine = LiveGameEngine.create(harness.host)
        try {
            runBlocking { engine.start() }
            val command = RenderCommand(
                commandId = "duplicate",
                kind = RenderCommandKind.SET_AUTOPILOT,
                x = 120,
                y = 240,
            )

            assertNull(harness.gate.submit(command))
            assertEquals("ALREADY_PENDING", harness.gate.submit(command)?.code)
            runBlocking { engine.runFrame() }
            val completed = harness.gate.submit(command)
            assertNotNull(completed)
            assertTrue(completed.accepted)

            val logSize = harness.session.commandLog.size()
            runBlocking { engine.runFrame() }

            assertEquals(logSize, harness.session.commandLog.size())
            assertEquals(completed, harness.gate.submit(command))
        } finally {
            runBlocking { engine.shutdown() }
            harness.close()
        }
    }

    @Test
    fun `engine path defaults to engine and accepts explicit legacy`() {
        assertEquals(EnginePath.ENGINE, configuredEnginePath(null))
        assertEquals(EnginePath.ENGINE, configuredEnginePath("engine"))
        assertEquals(EnginePath.ENGINE, configuredEnginePath(" live "))
        assertEquals(EnginePath.LEGACY, configuredEnginePath("legacy"))
        assertEquals(EnginePath.LEGACY, configuredEnginePath(" manual "))
    }

    @Test
    fun `engine path rejects unknown values`() {
        val error = assertFailsWith<IllegalArgumentException> {
            configuredEnginePath("fast")
        }

        assertTrue(error.message.orEmpty().contains("oncraft.engine.path"))
        assertTrue(error.message.orEmpty().contains("fast"))
    }

    private class BridgeHarness(
        val session: SystemSession,
        timeScale: Double,
    ) {
        data class SnapshotMark(val sequence: Long, val tick: Long)

        val gate = CommandGate()
        private val server = RenderTcpServer(0) { null }
        val snapshots = mutableListOf<SnapshotMark>()
        private val runtime = BridgeRuntime(
            session = session,
            mapper = SnapshotMapper(),
            gate = gate,
            server = server,
            snapshotTransform = { snapshot: RenderSnapshot ->
                snapshots += SnapshotMark(snapshot.sequence, snapshot.tick)
                snapshot
            },
        )
        val host = BridgeLiveHost(
            tickSource = { session },
            runtime = runtime,
            timeScale = { timeScale },
        )
        private val loop = GameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { timeScale },
            onTick = {},
            onTickBatchDone = { ranTicks ->
                publishSnapshotAfterBatch(ranTicks, runtime::publishSnapshot)
            },
        )
        val ticks = mutableListOf<Long>()
        val submitResults = mutableListOf<CommandAck?>()

        fun submit(command: RenderCommand) {
            submitResults += gate.submit(command)
        }

        /** Mirrors BridgeMain's pre-engine loop order. */
        fun frame(setup: () -> Unit) {
            setup()
            runBlocking { runtime.drainCommands() }
            loop.runOnce()
            runBlocking { runtime.completePendingLanding() }
            ticks += session.gameTime.tick
        }

        fun close() {
            server.close()
        }
    }

    private fun session(): SystemSession {
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = ship.shipId,
            initialState = SystemState("sol", mapOf(ship.shipId to ship)),
        )
    }

    private companion object {
        const val FRAMES = 20

        val SCRIPT: Map<Int, RenderCommand> = mapOf(
            0 to RenderCommand(
                commandId = "move-1",
                kind = RenderCommandKind.SET_AUTOPILOT,
                x = 120,
                y = 240,
            ),
            // Applied already: CommandGate must return the stored ACK, not reapply.
            2 to RenderCommand(
                commandId = "move-1",
                kind = RenderCommandKind.SET_AUTOPILOT,
                x = 120,
                y = 240,
            ),
            3 to RenderCommand(commandId = "turn-1", kind = RenderCommandKind.START_TURN),
            16 to RenderCommand(
                commandId = "move-2",
                kind = RenderCommandKind.SET_AUTOPILOT,
                x = 40,
                y = 60,
            ),
        )
    }
}
