package org.oncraft.ui.desktop

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.session.api.FlightSession
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import kotlin.test.assertEquals

class UiGameLoopTest {
    private class CountingSession(
        val delegate: SystemSession,
    ) : FlightSession by delegate {
        var tickCalls: Int = 0
            private set

        override fun tick(n: Int): Result<SystemState> {
            tickCalls++
            return delegate.tick(n)
        }
    }

    private fun session(): CountingSession {
        val delegate = SystemSession(
            map = StarSystem(id = "test", name = "Test"),
            playerShipId = "player",
            initialState = SystemState(systemId = "test"),
        )
        delegate.startTurn()
        return CountingSession(delegate)
    }

    @Test
    fun `beforeTick observes state before simulation and afterTick observes result`() {
        // Arrange
        val session = session()
        val observations = mutableListOf<String>()
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { 1.0 },
            beforeTick = { observations += "before:${it.state.tick}" },
            afterTick = { observations += "after:${it.state.tick}" },
        )

        // Act
        val ranTicks = loop.runOnce()

        // Assert
        assertEquals(1, ranTicks)
        assertEquals(listOf("before:0", "after:1"), observations)
    }

    @Test
    fun `afterTick runs for every logic tick at accelerated speed`() {
        // Arrange
        val session = session()
        val observedTicks = mutableListOf<Long>()
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { 2.0 },
            beforeTick = {},
            afterTick = { observedTicks += it.state.tick },
        )

        // Act
        val ranTicks = loop.runOnce()

        // Assert
        assertEquals(2, ranTicks)
        assertEquals(listOf(1L, 2L), observedTicks)
    }

    @Test
    fun `paused loop does not run landing callbacks`() {
        // Arrange
        val session = session()
        var afterTickCalls = 0
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { true },
            timeScale = { 1.0 },
            beforeTick = {},
            afterTick = { afterTickCalls++ },
        )

        // Act
        val ranTicks = loop.runOnce()

        // Assert
        assertEquals(0, ranTicks)
        assertEquals(0, afterTickCalls)
    }
}
