package org.oncraft.ui.desktop

import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.session.api.FlightSession
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.GameTime

internal class LocationTransitionFixture(
    playerX: Int = 900,
    withEnemy: Boolean = false,
) {
    private val events = InMemoryEventStore()
    private val eventBus = InMemoryEventBus(events)
    val galaxy = GalaxyEngine(eventBus)
    val session: SystemSession
    val service: LocationTransitionService

    init {
        val model = Galaxy(
            id = "galaxy",
            title = "Test galaxy",
            startSystemId = "sol",
            startFuel = 20,
            systems = mapOf("sol" to systemMap()),
            routes = emptyList(),
        )
        kotlinx.coroutines.runBlocking { galaxy.start(model).getOrThrow() }
        val ships = buildMap {
            put("player", ship("player", playerX, 500))
            if (withEnemy) put("enemy", ship("enemy", 100, 100))
        }
        session = SystemSession(
            map = systemMap(),
            playerShipId = "player",
            initialState = SystemState(systemId = "sol", ships = ships, tick = 17),
            time = GameTime(tick = 7),
            eventBus = eventBus,
        )
        service = LocationTransitionService(galaxy) { session }
    }

    suspend fun current(): GalaxyState = galaxy.current().getOrThrow()

    companion object {
        fun systemMap() = StarSystem(
            id = "sol",
            name = "Sol",
            width = 1200,
            height = 1000,
            planets = listOf(
                Planet(
                    id = "earth",
                    name = "Earth",
                    coordinates = Coordinates(500, 500),
                    radius = 100,
                    facilities = listOf(
                        Facility("earth_spaceport", "Spaceport", FacilityType.SPACEPORT),
                    ),
                ),
            ),
        )

        fun session(timeTick: Long = 7): FlightSession = SystemSession(
            map = systemMap(),
            playerShipId = "player",
            initialState = SystemState(systemId = "sol"),
            time = GameTime(tick = timeTick),
        )

        private fun ship(id: String, x: Int, y: Int) = ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "scout", name = id),
            coordinates = Coordinates(x, y),
        )
    }
}
