package org.oncraft.ui.desktop

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.ui.desktop.world.LandingCoordinator
import org.oncraft.ui.desktop.world.NavigationState
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LandingCoordinatorTest {
    private class LandableSession(
        val delegate: SystemSession,
    ) : FlightSession by delegate {
        var tickCalls: Int = 0
            private set
        var worldPhaseOverride: WorldPhase? = null

        override val worldPhase: WorldPhase
            get() = worldPhaseOverride ?: delegate.worldPhase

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

    private fun loop(
        session: LandableSession,
        coordinator: LandingCoordinator,
        isPaused: () -> Boolean = { false },
        timeScale: () -> Double = { 1.0 },
        onWorldTick: () -> Unit = {},
    ) = UiGameLoop(
        tickSource = { session },
        isPaused = isPaused,
        timeScale = timeScale,
        beforeTick = {},
        afterTick = {
            onWorldTick()
            coordinator.onTick(it)
        },
        stopBatch = { coordinator.stopBatch },
    )

    @Test
    fun `landing completes once on tick 90 in planning`() {
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        var worldTicks = 0
        val loop = loop(session, coordinator, onWorldTick = { worldTicks++ })

        repeat(89) {
            coordinator.beginBatch()
            loop.runOnce()
        }
        val beforeFinalTick = coordinator.consumeCompletion()

        coordinator.beginBatch()
        loop.runOnce()
        val completion = coordinator.consumeCompletion()

        assertNull(beforeFinalTick)
        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        assertEquals("earth", completion?.second)
        assertNull(coordinator.consumeCompletion())
        assertEquals(90, session.tickCalls)
        assertEquals(90, worldTicks)
        assertEquals(1f, navigation.landingProgress)
    }

    @Test
    fun `later batch cannot recreate consumed landing completion`() {
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        val loop = loop(session, coordinator)

        repeat(90) {
            coordinator.beginBatch()
            loop.runOnce()
        }
        assertEquals("earth", coordinator.consumeCompletion()?.second)

        coordinator.beginBatch()
        loop.runOnce()

        assertNull(coordinator.consumeCompletion())
        assertEquals(90, session.tickCalls)
    }

    @Test
    fun `accelerated batch cannot skip tick 90 or duplicate completion`() {
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        val loop = loop(session, coordinator, timeScale = { 5.0 })

        repeat(17) {
            coordinator.beginBatch()
            loop.runOnce()
        }

        assertEquals(85, session.tickCalls)
        assertNull(coordinator.consumeCompletion())

        coordinator.beginBatch()
        val finalBatchTicks = loop.runOnce()

        assertEquals(5, finalBatchTicks)
        assertEquals(90, session.tickCalls)
        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        assertEquals("earth", coordinator.consumeCompletion()?.second)
        assertNull(coordinator.consumeCompletion())
    }

    @Test
    fun `landing outside the landing zone never completes`() {
        val navigation = NavigationState().apply { planLanding("mars", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        val loop = loop(session, coordinator, timeScale = { 5.0 })

        repeat(18) {
            coordinator.beginBatch()
            loop.runOnce()
        }

        assertEquals(90, session.tickCalls)
        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        assertEquals(1f, navigation.landingProgress)
        assertNull(coordinator.consumeCompletion())
    }

    @Test
    fun `landing does not complete while world is resolving`() {
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session().apply { worldPhaseOverride = WorldPhase.RESOLVING }
        val loop = loop(session, coordinator)

        repeat(90) {
            coordinator.beginBatch()
            loop.runOnce()
        }

        assertEquals(90, session.tickCalls)
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertNull(coordinator.consumeCompletion())
    }

    @Test
    fun `paused landing neither progresses nor simulates world`() {
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        var worldTicks = 0
        val loop = loop(
            session = session,
            coordinator = coordinator,
            isPaused = { true },
            timeScale = { 5.0 },
            onWorldTick = { worldTicks++ },
        )

        repeat(90) {
            coordinator.beginBatch()
            val ranTicks = loop.runOnce()
            assertEquals(0, ranTicks)
        }

        assertEquals(0, session.tickCalls)
        assertEquals(0, worldTicks)
        assertEquals(0f, navigation.landingProgress)
        assertNull(coordinator.consumeCompletion())
    }
}
