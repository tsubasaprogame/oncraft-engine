package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import kotlin.test.assertTrue

/**
 * Полный путь посадки: NPC получает `TravelTo(station)`, летит через
 * `NpcBehavior` → `DockAt` → `Landing` и должен оказаться в ангаре.
 *
 * В отличие от [NpcLandingCycleTest] (там `Landing` ставится вручную),
 * здесь NPC проходит решение сам — так проверяется вся цепочка,
 * включая троттлинг и постановку waypoint.
 */
class NpcLandingFullPathTest {

    private val stationPos = Coordinates(500, 500)

    private fun system(): StarSystem = StarSystem(
        id = "test_system",
        name = "Test System",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000,
        stations = listOf(
            StationLocation(
                stationId = "station_alpha",
                coordinates = stationPos,
                radius = 30,
                orbit = null,
            )
        )
    )

    private fun ship(id: String, coords: Coordinates): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "trader_template", name = "Trader"),
        coordinates = coords,
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_TRADER,
        faction = "merchants",
    )

    private fun runTrader(distance: Int, ticks: Int): InstanceLocation {
        val registry = InstanceRegistry()
        val start = Coordinates(stationPos.x + distance, stationPos.y)
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", start),
                state = InstanceState.ALIVE,
            )
        )
        // Стартовое намерение — лететь на станцию. Дальше решает NpcBehavior.
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.TravelTo("station_alpha", initialDistance = distance.toDouble())),
        )
        val session = SystemSession(
            map = system(),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test_system",
                ships = mapOf("trader_001" to ship("trader_001", start)),
            ),
            time = GameTime(tick = 0L),
            instanceRegistry = registry,
        )
        repeat(ticks) {
            session.startTurn()
            repeat(120) { session.tick(1) }
        }
        return registry.byId("trader_001")!!.location
    }

    @Test
    fun `trader reaches the hangar through the full behaviour loop`() {
        val loc = runTrader(distance = 40, ticks = 10)
        assertTrue(loc is InstanceLocation.InHangar, "trader must land, got $loc")
    }

    @Test
    fun `trader from medium range reaches the hangar`() {
        val loc = runTrader(distance = 120, ticks = 30)
        assertTrue(loc is InstanceLocation.InHangar, "trader must land from 120 units, got $loc")
    }
}
