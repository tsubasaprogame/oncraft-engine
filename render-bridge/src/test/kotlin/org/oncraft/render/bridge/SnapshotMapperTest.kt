package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SnapshotMapperTest {
    @Test
    fun `maps live session into stable immutable snapshot`() {
        // Arrange
        fun ship(id: String, x: Int, fractionX: Double, slots: List<Slot> = emptyList()) = ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "scout", name = id, slots = slots),
            coordinates = Coordinates(x, 100),
            fractionalAccum = Velocity(fractionX, 0.25),
            velocity = Velocity(1.0, 0.0),
        )
        val player = ship(
            "player", 10, 0.5,
            listOf(
                Slot(SlotType.WEAPON, 0, moduleId = "laser_mk1", enabled = false, energyAllocation = 80),
                Slot(SlotType.ENGINE, 1, moduleInstanceId = "engine-instance", energyAllocation = 120),
                Slot(SlotType.CARGO, 2),
            ),
        )
        val npc = ship("npc", 50, 0.0)
        val planet = Planet(
            id = "earth",
            coordinates = Coordinates(300, 400),
            radius = 50,
            moons = listOf(Moon(id = "moon", radius = 10)),
        )
        val map = StarSystem(
            id = "sol",
            planets = listOf(planet),
            stations = listOf(StationLocation("station", Coordinates(200, 250), 20)),
        )
        val session = SystemSession(
            map = map,
            playerShipId = player.shipId,
            initialState = SystemState("sol", linkedMapOf(npc.shipId to npc, player.shipId to player)),
            time = GameTime(tick = 42),
        )
        val mapper = SnapshotMapper()

        // Act
        val first = mapper.map(session)
        val second = mapper.map(session)

        // Assert
        assertEquals(1, first.sequence)
        assertEquals(2, second.sequence)
        assertEquals(42, first.tick)
        assertEquals("sol", first.systemId)
        assertEquals(listOf("npc", "player"), first.ships.map { it.id })
        val mappedPlayer = first.ships.last()
        assertTrue(mappedPlayer.player)
        assertFalse(first.ships.first().player)
        assertEquals(10.5f, mappedPlayer.position.x)
        assertEquals(100.25f, mappedPlayer.position.y)
        assertEquals(listOf("laser_mk1", "engine-instance"), mappedPlayer.modules.map { it.moduleId })
        assertEquals(listOf(0, 1), mappedPlayer.modules.map { it.slotIndex })
        assertEquals(listOf("earth", "moon", "station"), first.bodies.map { it.id })
        assertEquals(
            listOf(RenderBodyKind.PLANET, RenderBodyKind.MOON, RenderBodyKind.STATION),
            first.bodies.map { it.kind },
        )
        assertEquals(300f, first.bodies[0].position.x)
        assertEquals(300f, first.bodies[1].position.x)
    }
}
