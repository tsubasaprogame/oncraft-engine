package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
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
