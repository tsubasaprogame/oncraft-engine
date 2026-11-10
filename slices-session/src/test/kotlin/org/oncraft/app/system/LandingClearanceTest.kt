package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LandingClearanceTest {

    @Test
    fun `large planet approach clears collider and autopilot arrives in landing zone`() {
        val session = session(moonRadius = null)
        assertApproachAndArrival(session, targetId = "planet", colliderRadius = 52.0)
    }

    @Test
    fun `large moon approach clears collider and autopilot arrives in landing zone`() {
        val session = session(moonRadius = 100)
        assertApproachAndArrival(session, targetId = "moon", colliderRadius = 120.0)
    }

    @Test
    fun `diagonal integer approach preserves clearance and autopilot arrival`() {
        val session = session(moonRadius = null, playerX = 800, playerY = 800)
        assertApproachAndArrival(session, targetId = "planet", colliderRadius = 52.0)
    }

    private fun assertApproachAndArrival(session: SystemSession, targetId: String, colliderRadius: Double) {
        val approach = session.nearestLandingPoint(targetId)
        assertNotNull(approach)
        val dx = (approach.x - CENTER).toDouble()
        val dy = (approach.y - CENTER).toDouble()
        val targetDistance = kotlin.math.sqrt(dx * dx + dy * dy)
        assertTrue(
            targetDistance >= colliderRadius + DEFAULT_SHIP_RADIUS,
            "approach must clear collider and ship: distance=$targetDistance collider=$colliderRadius",
        )

        session.setAutopilotTarget(approach)
        var ticks = 0
        while (session.playerShip()?.targetCoordinates != null && ticks < 400) {
            session.tick(1)
            ticks++
        }

        assertNull(session.playerShip()?.targetCoordinates, "autopilot must reach its approach target")
        assertTrue(
            session.canLand(targetId),
            "arrived ship must be inside the landing zone: approach=$approach ship=${session.playerShip()}",
        )
    }

    private fun session(
        moonRadius: Int?,
        playerX: Int = CENTER + 300,
        playerY: Int = CENTER,
    ): SystemSession {
        val planet = Planet(
            id = "planet",
            radius = 100,
            coordinates = Coordinates(CENTER, CENTER),
            moons = if (moonRadius == null) {
                emptyList()
            } else {
                listOf(Moon(id = "moon", radius = moonRadius))
            },
        )
        val map = StarSystem(
            id = "sys",
            name = "Test",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 2000,
            height = 2000,
            planets = listOf(planet),
        )
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "tpl", name = "player"),
            coordinates = Coordinates(playerX, playerY),
            controller = ControllerType.PLAYER_MANUAL,
        )
        return SystemSession(
            map = map,
            playerShipId = "player",
            initialState = SystemState(systemId = "sys", ships = mapOf("player" to player)),
        )
    }

    private companion object {
        const val CENTER = 500
        const val DEFAULT_SHIP_RADIUS = 0.5
    }
}
