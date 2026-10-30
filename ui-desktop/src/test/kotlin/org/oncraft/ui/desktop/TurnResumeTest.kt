package org.oncraft.ui.desktop

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.session.api.WorldPhase
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class TurnResumeTest {
    private fun planningSession() = SystemSession(
        map = StarSystem(id = "test", name = "Test"),
        playerShipId = "player",
        initialState = SystemState(systemId = "test"),
    )

    @Test
    fun `successful production turn start resumes externally paused loop`() {
        // Arrange
        val session = planningSession()
        var paused = true
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { paused },
            timeScale = { 1.0 },
            beforeTick = {},
            afterTick = {},
        )

        // Act
        val started = org.oncraft.ui.desktop.combat.resumeAfterTurnStart(
            session.startTurn() is Result.Success,
        ) { paused = false }
        val ranTicks = loop.runOnce()

        // Assert
        kotlin.test.assertTrue(started)
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals(1, ranTicks, "Успешный старт хода должен снять внешнюю паузу")
        assertFalse(paused)
    }

    @Test
    fun `failed turn start keeps external pause`() {
        // Arrange
        val session = planningSession()
        session.startTurn()
        var paused = true

        // Act
        val started = org.oncraft.ui.desktop.combat.resumeAfterTurnStart(
            session.startTurn() is Result.Success,
        ) { paused = false }

        // Assert
        assertFalse(started)
        kotlin.test.assertTrue(paused)
    }

    @Test
    fun `auto continue resumes externally paused loop after successful start`() {
        // Arrange
        val session = planningSession()
        val worldState = org.oncraft.ui.desktop.world.SystemViewState().apply {
            autoContinue = true
        }
        var paused = true
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { paused },
            timeScale = { 1.0 },
            beforeTick = {},
            afterTick = {},
        )

        // Act
        org.oncraft.ui.desktop.combat.CombatHandlers.autoContinueTurn(worldState, session) {
            paused = false
        }
        val ranTicks = loop.runOnce()

        // Assert
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals(1, ranTicks)
        assertFalse(paused)
    }
}
