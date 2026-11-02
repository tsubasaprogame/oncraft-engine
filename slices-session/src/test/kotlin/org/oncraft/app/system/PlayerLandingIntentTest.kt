package org.oncraft.app.system

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.session.api.LandingIntent
import org.oncraft.session.api.PendingPlayerDocking
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerLandingIntentTest {
    @Test
    fun `request inside zone creates pending without flight`() {
        val session = sessionAt(510)

        session.requestLanding("p1", Coordinates(510, 500)).getOrThrow()

        assertEquals(LandingIntent("test_sys", "p1", 0L), session.landingIntent)
        assertEquals(PendingPlayerDocking("test_sys", "p1"), session.pendingPlayerDocking)
        assertNull(session.playerShip()?.targetCoordinates)
    }

    @Test
    fun `entering zone after movement creates pending on the same tick`() {
        val session = sessionAt(570)
        session.requestLanding("p1", Coordinates(532, 500)).getOrThrow()
        session.startTurn().getOrThrow()

        while (session.pendingPlayerDocking == null && session.state.tick < 90) {
            session.tick(1).getOrThrow()
        }

        assertEquals(PendingPlayerDocking("test_sys", "p1"), session.pendingPlayerDocking)
        assertTrue(session.canLand("p1"))
    }

    @Test
    fun `automatic and explicit completion replay identically through takeoff`() = runBlocking {
        val automatic = sessionAt(570)
        val manual = sessionAt(570)
        val automaticGalaxy = GalaxyEngine()
        val manualGalaxy = GalaxyEngine()
        val galaxy = Galaxy(
            id = "galaxy",
            title = "Test galaxy",
            startSystemId = "test_sys",
            systems = mapOf("test_sys" to automatic.map),
            routes = emptyList(),
        )
        automaticGalaxy.start(galaxy).getOrThrow()
        manualGalaxy.start(galaxy).getOrThrow()
        val automaticTransitions = LocationTransitionService(automaticGalaxy) { automatic }
        val manualTransitions = LocationTransitionService(manualGalaxy) { manual }

        automaticTransitions.plan("p1").getOrThrow()
        manualTransitions.plan("p1").getOrThrow()
        while (automatic.pendingPlayerDocking == null && automatic.state.tick < 90) {
            automatic.tick(1).getOrThrow()
            manual.tick(1).getOrThrow()
        }
        assertEquals(PendingPlayerDocking("test_sys", "p1"), automatic.pendingPlayerDocking)
        assertEquals(automatic.pendingPlayerDocking, manual.pendingPlayerDocking)

        automaticTransitions.completeLanding("p1").getOrThrow()
        manualTransitions.completeLanding("p1").getOrThrow()

        assertEquals(automatic.state, manual.state)
        assertEquals(automatic.gameTime, manual.gameTime)
        assertEquals(automatic.landingIntent, manual.landingIntent)
        assertNull(automatic.pendingPlayerDocking)
        assertNull(manual.pendingPlayerDocking)
        assertEquals(automaticGalaxy.current().getOrThrow(), manualGalaxy.current().getOrThrow())

        automaticTransitions.takeoff().getOrThrow()
        manualTransitions.takeoff().getOrThrow()

        assertEquals(automatic.state, manual.state)
        assertEquals(automatic.gameTime, manual.gameTime)
        assertEquals(automaticGalaxy.current().getOrThrow(), manualGalaxy.current().getOrThrow())
    }

    private fun sessionAt(x: Int): SystemSession {
        val map = StarSystem(
            id = "test_sys",
            name = "Test",
            planets = listOf(
                Planet(id = "p1", coordinates = Coordinates(500, 500), radius = 100),
            ),
        )
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "tpl", name = "Player"),
            coordinates = Coordinates(x, 500),
            velocity = Velocity.ZERO,
            controller = ControllerType.PLAYER_MANUAL,
        )
        return SystemSession(
            map = map,
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test_sys",
                ships = mapOf("player" to player),
            ),
        )
    }
}
