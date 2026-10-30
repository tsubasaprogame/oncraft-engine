package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import kotlin.test.assertEquals
import kotlin.test.assertSame

class AdvanceTimeRegressionTest {
    @Test
    fun `advanceTime changes clock without simulating world`() {
        // Arrange
        fun ship(id: String, x: Int, targetX: Int) = ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "scout", name = id),
            coordinates = Coordinates(x, 100),
            velocity = Velocity(1.0, 0.0),
            controller = ControllerType.AI_TRADER,
            targetCoordinates = Coordinates(targetX, 100),
        )
        val initial = SystemState(
            systemId = "sol",
            ships = mapOf("player" to ship("player", 10, 400), "npc" to ship("npc", 50, 500)),
        )
        val session = SystemSession(
            map = StarSystem(id = "sol", name = "Sol"),
            playerShipId = "player",
            initialState = initial,
            time = GameTime(tick = 7),
        )
        session.startTurn()
        val phase = session.worldPhase
        val remaining = session.worldTickRemaining
        val combat = session.combatState

        // Act
        session.advanceTime(GameTime.SECONDS_PER_HOUR.toDouble())

        // Assert
        assertEquals(97L, session.gameTime.tick)
        assertSame(initial, session.state)
        assertEquals(phase, session.worldPhase)
        assertEquals(remaining, session.worldTickRemaining)
        assertSame(combat, session.combatState)
    }
}
