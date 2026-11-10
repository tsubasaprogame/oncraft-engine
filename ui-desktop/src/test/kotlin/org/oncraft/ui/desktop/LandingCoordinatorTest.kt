package org.oncraft.ui.desktop

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.PendingPlayerDocking
import org.oncraft.session.api.WorldPhase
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
        var worldPhaseOverride: WorldPhase? = null
        var pendingOverride: PendingPlayerDocking? = null

        override val worldPhase: WorldPhase
            get() = worldPhaseOverride ?: delegate.worldPhase

        override val pendingPlayerDocking: PendingPlayerDocking?
            get() = pendingOverride ?: delegate.pendingPlayerDocking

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
    fun `domain pending completes immediately and only once`() {
        val session = session().apply {
            pendingOverride = PendingPlayerDocking("test", "earth")
        }
        val coordinator = LandingCoordinator(NavigationState())
        coordinator.beginBatch()

        coordinator.onTick(session)

        assertTrue(coordinator.stopBatch)
        assertEquals("earth", coordinator.consumeCompletion()?.second)
        assertNull(coordinator.consumeCompletion())
    }

    @Test
    fun `later batch cannot recreate completion after domain pending clears`() {
        val coordinator = LandingCoordinator(NavigationState())
        val session = session().apply {
            pendingOverride = PendingPlayerDocking("test", "earth")
        }
        val loop = loop(session, coordinator)

        coordinator.beginBatch()
        loop.runOnce()
        assertEquals("earth", coordinator.consumeCompletion()?.second)
        session.pendingOverride = null

        coordinator.beginBatch()
        loop.runOnce()

        assertNull(coordinator.consumeCompletion())
        assertEquals(2, session.tickCalls)
    }

    @Test
    fun `accelerated batch stops on the tick that creates domain pending`() {
        val coordinator = LandingCoordinator(NavigationState())
        val session = session()
        var worldTicks = 0
        val loop = loop(
            session = session,
            coordinator = coordinator,
            timeScale = { 5.0 },
            onWorldTick = {
                worldTicks++
                if (worldTicks == 2) {
                    session.pendingOverride = PendingPlayerDocking("test", "earth")
                }
            },
        )

        coordinator.beginBatch()
        val ran = loop.runOnce()

        assertEquals(2, ran)
        assertEquals(2, session.tickCalls)
        assertEquals("earth", coordinator.consumeCompletion()?.second)
        assertNull(coordinator.consumeCompletion())
    }

    @Test
    fun `navigation intent without domain pending never completes`() {
        val navigation = NavigationState().apply { planLanding("earth", null) }
        val coordinator = LandingCoordinator(navigation)
        val session = session()
        val loop = loop(session, coordinator, timeScale = { 5.0 })

        repeat(18) {
            coordinator.beginBatch()
            loop.runOnce()
        }

        assertEquals(90, session.tickCalls)
        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        assertNull(coordinator.consumeCompletion())
    }

    @Test
    fun `domain pending completes independently of world phase`() {
        val coordinator = LandingCoordinator(NavigationState())
        val session = session().apply {
            worldPhaseOverride = WorldPhase.RESOLVING
            pendingOverride = PendingPlayerDocking("test", "earth")
        }

        coordinator.onTick(session)

        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals("earth", coordinator.consumeCompletion()?.second)
    }

    @Test
    fun `paused landing neither completes nor simulates world without domain pending`() {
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
        assertNull(coordinator.consumeCompletion())
    }
}
