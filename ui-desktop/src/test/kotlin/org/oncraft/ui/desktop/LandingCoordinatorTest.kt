package org.oncraft.ui.desktop

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.session.api.FlightSession
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.ui.desktop.world.LandingCoordinator
import org.oncraft.ui.desktop.world.NavigationState
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LandingCoordinatorTest {
    private class LandableSession(
        val delegate: SystemSession,
    ) : FlightSession by delegate {
        var tickCalls: Int = 0
            private set

        override fun tick(n: Int): Result<SystemState> {
            tickCalls++
            return delegate.tick(n)
        }

        override fun canLand(targetId: String): Boolean = targetId == "earth"
    }

    private fun session(): LandableSession {
        val delegate = SystemSession(
            map = StarSystem(id = "test", name = "Test"),
            playerShipId = "player",
            initialState = SystemState(systemId = "test"),
        )
        delegate.startTurn()
        return LandableSession(delegate)
    }

    @Test
    fun `landing progresses to completion and stops extra world ticks`() {
        // Arrange
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        var worldTicks = 0
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { false },
            timeScale = { 3.0 },
            beforeTick = {},
            afterTick = {
                worldTicks++
                coordinator.onTick(it)
            },
            stopBatch = { coordinator.stopBatch },
        )

        // Act
        repeat(30) {
            coordinator.beginBatch()
            loop.runOnce()
        }
        val beforeFinalTick = coordinator.consumeCompletion()
        val progressBeforeFinalTick = navigation.landingProgress
        coordinator.beginBatch()
        loop.runOnce()
        val completion = coordinator.consumeCompletion()

        // Assert
        assertNull(beforeFinalTick)
        assertEquals(0.99f, progressBeforeFinalTick, 0.0001f)
        assertEquals("earth", completion?.second)
        assertEquals(31, session.tickCalls, "Каждый пакет ×3 останавливается после одного реального тика")
        assertEquals(31, worldTicks)
        assertTrue(navigation.landingProgress >= 1f)
    }

    @Test
    fun `paused landing neither progresses nor simulates world`() {
        // Arrange
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        var worldTicks = 0
        val loop = UiGameLoop(
            tickSource = { session },
            isPaused = { true },
            timeScale = { 3.0 },
            beforeTick = {},
            afterTick = {
                worldTicks++
                coordinator.onTick(it)
            },
            stopBatch = { coordinator.stopBatch },
        )

        // Act
        coordinator.beginBatch()
        val ranTicks = loop.runOnce()

        // Assert
        assertEquals(0, ranTicks)
        assertEquals(0, session.tickCalls)
        assertEquals(0, worldTicks)
        assertEquals(0f, navigation.landingProgress)
        assertNull(coordinator.consumeCompletion())
    }
}
