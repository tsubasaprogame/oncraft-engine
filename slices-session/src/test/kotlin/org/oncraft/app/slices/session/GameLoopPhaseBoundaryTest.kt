package org.oncraft.app.slices.session

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import kotlin.test.assertEquals
import kotlin.test.assertSame

class GameLoopPhaseBoundaryTest {
    @Test
    fun `one remaining turn tick limits a five tick batch`() {
        val session = SystemSession(
            map = StarSystem(id = "test", name = "Test"),
            playerShipId = "player",
            initialState = SystemState(systemId = "test"),
        )
        session.startTurn()
        session.tick(SystemSession.TURN_TICKS - 1)
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals(1, session.worldTickRemaining)
        val tickBeforeBatch = session.gameTime.tick
        var onTickCalls = 0
        var worldSession: FlightSession? = null
        var worldTick: Long? = null
        val batchResults = mutableListOf<Boolean>()
        val loop = GameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { 5.0 },
            onTick = { onTickCalls++ },
            onWorldTick = { current, tick ->
                worldSession = current
                worldTick = tick
            },
            onTickBatchDone = batchResults::add,
        )

        val ranTicks = loop.runOnce()

        assertEquals(tickBeforeBatch + 1, session.gameTime.tick)
        assertEquals(tickBeforeBatch + 1, session.state.tick)
        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        assertEquals(0, session.worldTickRemaining)
        assertEquals(1, ranTicks)
        assertEquals(1, onTickCalls)
        assertSame(session, worldSession)
        assertEquals(tickBeforeBatch + 1, worldTick)
        assertEquals(listOf(true), batchResults)
    }
}
