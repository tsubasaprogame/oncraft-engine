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
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * Корабль входит в зону `DockAt` (== [NpcAiMath.LANDING_ZONE_RADIUS]) и
 * начинает `Landing`. Корабль замораживается, цель едет по орбите.
 *
 * За `HANGAR_LANDING_TICKS` (10) станция смещается. Ветка дрейфа двигает
 * корабль к станции **на 1/10 расстояния в тик** — значит за 10 тиков он
 * подходит примерно к 65% пути, но точку завершения проверяют на
 * `distance > LANDING_ZONE_RADIUS * 1.5`. Если стартовое расстояние было
 * близко к границе зоны, станция успевает уйти — и посадка откатывается.
 *
 * Тест фиксирует требование: если NPC вошёл в зону триггера, он садится
 * **на следующем же** завершении, без откатов.
 */
class NpcLandingZoneRaceTest {

    private fun system(periodTicks: Long): StarSystem = StarSystem(
        id = "test_system",
        name = "Test System",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 2000,
        height = 2000,
        stations = listOf(
            StationLocation(
                stationId = "station_alpha",
                coordinates = Coordinates(1000, 1000),
                radius = 30,
                orbit = Orbit(
                    centerX = 1000.0,
                    centerY = 1000.0,
                    radius = 300.0,
                    periodTicks = periodTicks,
                ),
            )
        )
    )

    private fun ship(id: String, coords: Coordinates) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "trader_template", name = "Trader"),
        coordinates = coords,
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_TRADER,
        faction = "merchants",
    )

    /** Возвращает: сел ли NPC, и как долго это заняло (в тиках). */
    private fun runAtEdgeOfZone(periodTicks: Long, offsetFromStation: Int): Pair<Boolean, Int> {
        val map = system(periodTicks)
        val tick0 = 0L
        val st = map.stations.first().positionAtFloat(tick0)
        val start = Coordinates(st.first.toInt() + offsetFromStation, st.second.toInt())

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
            time = GameTime(tick = tick0),
            instanceRegistry = registry,
        )

        var landedAt = -1
        for (t in 1..400) {
            session.startTurn()
            session.tick(1)
            if (landedAt < 0 && registry.byId("trader_001")!!.location is InstanceLocation.InHangar) {
                landedAt = t
            }
            if (landedAt > 0) break
        }
        return (registry.byId("trader_001")!!.location is InstanceLocation.InHangar) to landedAt
    }

    @Test
    fun `landing at the near edge of the zone completes`() {
        val (landed, _) = runAtEdgeOfZone(periodTicks = 900L, offsetFromStation = 30)
        assertTrue(landed, "30 units from station — must land")
    }

    @Test
    fun `landing at the far edge of the trigger zone completes`() {
        // Чуть меньше LANDING_ZONE_RADIUS (50) — самый край, где DockAt ещё срабатывает.
        val offset = (NpcAiMath.LANDING_ZONE_RADIUS - 2).toInt()
        val (landed, _) = runAtEdgeOfZone(periodTicks = 900L, offsetFromStation = offset)
        assertTrue(landed, "$offset units (just inside trigger) — must land")
    }

    @Test
    fun `landing at the far edge of the trigger zone completes on a fast orbit`() {
        val offset = (NpcAiMath.LANDING_ZONE_RADIUS - 2).toInt()
        val (landed, _) = runAtEdgeOfZone(periodTicks = 120L, offsetFromStation = offset)
        assertTrue(landed, "$offset units on fast orbit — must land")
    }
}
