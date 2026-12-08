package org.oncraft.app.slices.session.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.app.slices.session.GameLoop
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.replay.save.AutoSaveService
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Proves the EngineApp frame is a wrapper around the legacy loop, not a second
 * simulation path. Both runs apply the same scripted commands, use the same
 * `GameLoop` accumulator and must end with byte-identical save/replay inputs.
 */
class LiveGameEngineParityTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `engine frame matches legacy loop tick state and replay log`() = runBlocking {
        val legacySession = session()
        val engineSession = session()
        val legacy = LegacyHarness(legacySession, timeScale = 1.7)
        val host = SessionHost(engineSession, timeScale = 1.7)
        val engine = LiveGameEngine.create(host)
        engine.start()

        repeat(FRAMES) { frame ->
            val command = SCRIPT[frame]
            legacy.frame(command)
            host.nextCommand = command
            engine.runFrame()
        }
        engine.shutdown()

        assertEquals(legacy.ticks, host.ticks, "tick sequence changed")
        assertEquals(FRAMES, host.simulateCalls, "the engine frame ticked more than once")
        assertEquals(legacySession.state, engineSession.state, "system state diverged")
        assertEquals(legacySession.gameTime, engineSession.gameTime, "game time diverged")
        assertEquals(
            legacySession.commandLog.snapshot(),
            engineSession.commandLog.snapshot(),
            "replay command log diverged",
        )

        val av = AutoSaveService(tempDir)
        assertEquals(
            av.toJson(legacySession.state),
            av.toJson(engineSession.state),
            "serialized save state diverged",
        )
        assertTrue(legacy.ticks.last() > 0L, "scenario must actually tick")
    }

    private class LegacyHarness(
        private val session: SystemSession,
        timeScale: Double,
    ) {
        private val loop = GameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { timeScale },
            onTick = {},
        )
        val ticks = mutableListOf<Long>()

        fun frame(command: ((SystemSession) -> Unit)?) {
            command?.invoke(session)
            loop.runOnce()
            ticks += session.gameTime.tick
        }
    }

    private class SessionHost(
        private val session: SystemSession,
        timeScale: Double,
    ) : LiveGameHost {
        private val loop = GameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { timeScale },
            onTick = {},
        )
        var nextCommand: ((SystemSession) -> Unit)? = null
        val ticks = mutableListOf<Long>()
        var simulateCalls = 0

        override fun currentTick(): Long = session.gameTime.tick

        override suspend fun applyCommands() {
            nextCommand?.invoke(session)
            nextCommand = null
        }

        override fun simulate(): Int {
            simulateCalls++
            val ran = loop.runOnce()
            ticks += session.gameTime.tick
            return ran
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

        val SCRIPT: Map<Int, (SystemSession) -> Unit> = mapOf(
            0 to { session -> session.startTurn() },
            1 to { session -> session.setAutopilotTarget(Coordinates(120, 240)) },
            6 to { session -> session.applyCommand(ShipCommand(thrust = 1.0)) },
            10 to { session -> session.clearAutopilot() },
            14 to { session -> session.setAutopilotTarget(Coordinates(40, 60)) },
        )
    }
}
