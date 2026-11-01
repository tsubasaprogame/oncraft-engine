package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BridgeMainTest {
    @Test
    fun `default start keeps the player position unchanged`() {
        val session = session()

        startNearLandingTarget(session, null)

        assertEquals(Coordinates(0, 0), session.playerShip()?.coordinates)
        assertFalse(session.canLand("earth"))
    }

    @Test
    fun `opt-in start places the player in the requested landing zone`() {
        val session = session()

        startNearLandingTarget(session, "earth")

        assertEquals(Coordinates(500, 500), session.playerShip()?.coordinates)
        assertTrue(session.canLand("earth"))
    }

    private fun session(): SystemSession {
        val system = StarSystem(
            id = "sol",
            name = "Sol",
            planets = listOf(
                Planet(
                    id = "earth",
                    name = "Earth",
                    coordinates = Coordinates(500, 500),
                    radius = 100,
                ),
            ),
        )
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout", name = "Player"),
            coordinates = Coordinates(0, 0),
        )
        return SystemSession(
            map = system,
            playerShipId = ship.shipId,
            initialState = SystemState(systemId = "sol", ships = mapOf(ship.shipId to ship)),
        )
    }
}
