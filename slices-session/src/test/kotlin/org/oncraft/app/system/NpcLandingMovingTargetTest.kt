package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.combat.model.ai.NpcAiMath
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.Orbit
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
 * Посадка на **движущуюся** цель (орбитальная станция / планета).
 *
 * Во время `Landing` корабль замораживается (`velocity = ZERO`), а цель
 * продолжает двигаться по орбите. Если корабль не «догоняет» её в ветке
 * дрейфа, расстояние на момент завершения превышает зону — и посадка
 * откатывается в `TravelTo`. Затем цикл повторяется: снова `DockAt`
 * (расстояние уже < 50?) → `Landing` → заморозка → откат.
 *
 * Это и есть «не могут приземлиться»: на быстрой орбите NPC никогда не
 * попадает в зону завершения.
 */
class NpcLandingMovingTargetTest {

    private fun systemWithOrbitingStation(periodTicks: Long): StarSystem = StarSystem(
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
                coordinates = Coordinates(500, 500),
                radius = 30,
                orbit = Orbit(
                    centerX = 500.0,
                    centerY = 500.0,
                    radius = 200.0,
                    periodTicks = periodTicks,
                ),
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

    private fun runLandingOnOrbit(periodTicks: Long, ticks: Int): InstanceLocation {
        val map = systemWithOrbitingStation(periodTicks)
        val stationStart = map.stations.first().positionAtFloat(0L)
        // Ставим корабль рядом с *стартовой* позицией станции.
        val start = Coordinates(stationStart.first.toInt() + 20, stationStart.second.toInt())

        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", start),
                state = InstanceState.ALIVE,
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 0L)),
        )
        val session = SystemSession(
            map = map,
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
            repeat(20) { session.tick(1) }
        }
        return registry.byId("trader_001")!!.location
    }

    @Test
    fun `landing on a slowly orbiting station completes`() {
        val loc = runLandingOnOrbit(periodTicks = 8760L, ticks = 5)
        assertTrue(loc is InstanceLocation.InHangar, "slow orbit — must land, got $loc")
    }

    /**
     * Быстрая орбита: за 10 тиков посадки станция уходит дальше зоны.
     * Корабль обязан либо догнать её (дрейф), либо сесть там, где был.
     */
    @Test
    fun `landing on a fast orbiting station still completes`() {
        val loc = runLandingOnOrbit(periodTicks = 60L, ticks = 5)
        assertTrue(loc is InstanceLocation.InHangar, "fast orbit — must land, got $loc")
    }

    @Test
    fun `completion uses the same zone as the dock trigger`() {
        val map = systemWithOrbitingStation(periodTicks = 60L)
        val target = map.stations.first().positionAtFloat(0L)
        val position = target.first + 49f to target.second

        assertTrue(
            org.oncraft.app.slices.session.location.DockingGeometry.contains(
                map,
                0L,
                "station_alpha",
                position,
            ),
        )
        kotlin.test.assertEquals(50.0, NpcAiMath.LANDING_ZONE_RADIUS)
    }
}
