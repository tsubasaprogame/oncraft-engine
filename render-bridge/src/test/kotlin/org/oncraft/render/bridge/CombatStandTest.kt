package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CombatStandTest {
    @Test
    fun `disabled combat stand keeps npc positions unchanged`() {
        val session = session()

        prepareCombatStand(session, enabled = false)

        assertEquals(Coordinates(10, 0), session.state.findShip("near")?.coordinates)
        assertEquals(Coordinates(500, 0), session.state.findShip("far")?.coordinates)
    }

    @Test
    fun `combat stand moves only the nearest npc within laser range`() {
        val session = session()

        prepareCombatStand(session, enabled = true)

        val near = session.state.findShip("near")!!
        assertEquals(Coordinates(100, 0), near.coordinates)
        assertEquals(Velocity.ZERO, near.velocity)
        assertEquals(null, near.targetCoordinates)
        assertEquals(Coordinates(500, 0), session.state.findShip("far")?.coordinates)
    }

    @Test
    fun `combat stand materializes a real npc when space is empty`() {
        val session = session(includeNpcs = false)

        prepareCombatStand(session, enabled = true) {
            ship("from-hangar", 0)
        }

        assertEquals(Coordinates(100, 0), session.state.findShip("from-hangar")?.coordinates)
    }

    @Test
    fun `combat stand requires a living npc`() {
        val session = session(includeNpcs = false)

        assertFailsWith<IllegalStateException> {
            prepareCombatStand(session, enabled = true)
        }
    }

    private fun session(includeNpcs: Boolean = true): SystemSession {
        val player = ship("player", 0)
        val npcs = if (includeNpcs) {
            listOf(
                ship("near", 10).copy(velocity = Velocity(2.0, 1.0), targetCoordinates = Coordinates(50, 50)),
                ship("far", 500),
            )
        } else {
            emptyList()
        }
        val ships = (listOf(player) + npcs).associateBy { it.shipId }
        return SystemSession(
            map = StarSystem(id = "sol", name = "Sol"),
            playerShipId = player.shipId,
            initialState = SystemState(systemId = "sol", ships = ships),
        )
    }

    private fun ship(id: String, x: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(x, 0),
    )
}
