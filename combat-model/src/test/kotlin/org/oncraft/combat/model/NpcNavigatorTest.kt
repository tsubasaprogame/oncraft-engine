package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.*
import org.oncraft.system.state.*
import org.oncraft.ship.model.ShipInstance
import org.oncraft.world.model.NpcGoal

class NpcNavigatorTest {

    @Test
    fun `Idle returns null`() {
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Idle,
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertNull(waypoint)
    }

    @Test
    fun `TravelTo planet returns planet coordinates`() {
        val system = mockStarSystemWithPlanet("earth", x = 100, y = 200)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.TravelTo("earth"),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertEquals(Coordinates(100, 200), waypoint)
    }

    @Test
    fun `TravelTo unknown object returns null`() {
        val system = mockStarSystem()
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.TravelTo("unknown-planet"),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertNull(waypoint)
    }

    @Test
    fun `Patrol returns first waypoint when far from all`() {
        val waypoints = listOf(
            Coordinates(100, 100),
            Coordinates(200, 200),
            Coordinates(300, 300)
        )
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Patrol(waypoints),
            currentPosition = Coordinates(50, 50),
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 0
        )
        // Первая точка — (100, 100)
        assertEquals(Coordinates(100, 100), waypoint)
    }

    @Test
    fun `Patrol returns next waypoint when near first`() {
        val waypoints = listOf(
            Coordinates(100, 100),
            Coordinates(200, 200),
            Coordinates(300, 300)
        )
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Patrol(waypoints),
            currentPosition = Coordinates(95, 95),  // близко к (100, 100)
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 0
        )
        // Должна вернуться следующая точка — (200, 200)
        assertEquals(Coordinates(200, 200), waypoint)
    }

    @Test
    fun `Patrol cycles back to first when all reached`() {
        val waypoints = listOf(
            Coordinates(100, 100),
            Coordinates(200, 200)
        )
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Patrol(waypoints),
            currentPosition = Coordinates(195, 195),  // близко ко всем точкам
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 0
        )
        // Циклический патруль — возвращается к первой
        assertEquals(Coordinates(100, 100), waypoint)
    }

    @Test
    fun `Patrol returns null for empty waypoints`() {
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Patrol(emptyList()),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertNull(waypoint)
    }

    @Test
    fun `FleeFrom targets nearest hangar when present`() {
        // TD-78 Step 6 (фикс 4): торговец бежит к ближайшему ангару.
        val map = StarSystem(
            id = "test-system",
            name = "Test System",
            width = 1000,
            height = 1000,
            planets = listOf(
                Planet(
                    id = "hangar-planet",
                    name = "hangar-planet",
                    type = PlanetType.ROCKY,
                    coordinates = Coordinates(400, 400),
                    radius = 50,
                    orbit = null,
                    facilities = listOf(
                        Facility(id = "sp", name = "sp", type = FacilityType.SPACEPORT)
                    ),
                    moons = emptyList()
                )
            ),
            jumpPoints = emptyList(),
            stations = emptyList(),
            asteroidFields = emptyList()
        )
        val state = mockSystemStateWithShip("threat-1", x = 100f, y = 100f)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.FleeFrom("threat-1"),
            currentPosition = Coordinates(0, 0),
            systemState = state,
            systemMap = map,
            tick = 0
        )
        assertEquals(Coordinates(400, 400), waypoint)  // летим к ангару, не от угрозы
    }

    @Test
    fun `FleeFrom without hangars falls back away from threat within bounds`() {
        val state = mockSystemStateWithShip("threat-1", x = 100f, y = 100f)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.FleeFrom("threat-1"),
            currentPosition = Coordinates(600, 600),
            systemState = state,
            systemMap = mockStarSystem(),  // нет ангаров
            tick = 0
        )
        // Fallback: от угрозы, но не выходя за карту (0..1000).
        assertNotNull(waypoint)
        assertTrue(waypoint!!.x in 0..1000 && waypoint.y in 0..1000)
        assertTrue(waypoint.x > 600 && waypoint.y > 600)  // прочь от (100,100)
    }

    @Test
    fun `FleeFrom returns null when threat not found`() {
        val state = mockSystemState()
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.FleeFrom("unknown-ship"),
            currentPosition = Coordinates(0, 0),
            systemState = state,
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertNull(waypoint)
    }

    @Test
    fun `Escort returns target ship position`() {
        val state = mockSystemStateWithShip("escort-target", x = 300f, y = 400f)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Escort("escort-target"),
            currentPosition = Coordinates(0, 0),
            systemState = state,
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertEquals(Coordinates(300, 400), waypoint)
    }

    @Test
    fun `Escort returns null when target not found`() {
        val state = mockSystemState()
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Escort("unknown-ship"),
            currentPosition = Coordinates(0, 0),
            systemState = state,
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertNull(waypoint)
    }

    @Test
    fun `DockAt station returns station coordinates`() {
        val system = mockStarSystemWithStation("station-1", x = 150, y = 250)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.DockAt("station-1", org.oncraft.world.model.DockReason.REFUEL),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertEquals(Coordinates(150, 250), waypoint)
    }

    @Test
    fun `WaitAt at station returns null to stand still`() {
        // TD-79a (Вариант B): WaitAt для СТАТИЧНОЙ цели (станция) = стоять на месте.
        val system = mockStarSystemWithStation("station-1", x = 500, y = 600)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.WaitAt("station-1", untilTick = 1000),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertNull(waypoint)
    }

    @Test
    fun `WaitAt at moving planet follows it`() {
        // TD-79a (Вариант B): WaitAt для ДВИЖУЩЕЙСЯ цели (планета) = следуем.
        val system = mockStarSystemWithPlanet("wait-planet", x = 500, y = 600)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.WaitAt("wait-planet", untilTick = 1000),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertEquals(Coordinates(500, 600), waypoint)
    }

    @Test
    fun `isStaticTarget true for station false for planet`() {
        val stationSystem = mockStarSystemWithStation("station-1", x = 500, y = 600)
        val planetSystem = mockStarSystemWithPlanet("planet-1", x = 500, y = 600)

        assertTrue(NpcNavigator.isStaticTarget("station-1", stationSystem))
        assertFalse(NpcNavigator.isStaticTarget("planet-1", planetSystem))
    }

    @Test
    fun `TravelTo moon returns moon absolute position`() {
        // TD-79a: луна — валидная цель; позиция = родитель + смещение по орбите.
        val system = mockStarSystemWithMoon("parent-planet", "luna")
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.TravelTo("luna", initialDistance = 500.0),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertNotNull(waypoint)
        // Планета в (1000, 1000) = центр орбиты луны; смещение по орбите (радиус 100)
        // на tick=0 (phase0=0) → луна в (1100, 1000).
        assertEquals(Coordinates(1100, 1000), waypoint)
    }

    @Test
    fun `WaitAt at moving moon follows it`() {
        // TD-79a (Вариант B): луна движется → waypoint обновляется каждый тик.
        val system = mockStarSystemWithMoon("parent-planet", "luna")
        val atTick0 = NpcNavigator.waypointFor(
            goal = NpcGoal.WaitAt("luna", untilTick = 1000),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        val atTickQuarter = NpcNavigator.waypointFor(
            goal = NpcGoal.WaitAt("luna", untilTick = 1000),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 25  // четверть оборота (periodTicks=100)
        )
        assertNotNull(atTick0)
        assertNotNull(atTickQuarter)
        assertNotEquals(atTick0, atTickQuarter, "Moon waypoint must update as it orbits")
    }

    @Test
    fun `WaitAt follows moon but quantizes waypoint to 5-tick grid`() {
        // TD-79a фикс A: в пределах одной 5-тиковой ячейки waypoint НЕ меняется
        // (анти-дрожание), но между ячейками — обновляется (слежение работает).
        val system = mockStarSystemWithMoon("parent-planet", "luna")

        fun wp(tick: Long): Coordinates? = NpcNavigator.waypointFor(
            goal = NpcGoal.WaitAt("luna", untilTick = 10_000),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = tick
        )

        // Тики 3 и 4 — одна ячейка [0..4] → одинаковый waypoint.
        assertEquals(wp(3), wp(4), "Waypoint must be stable within a 5-tick cell")
        // Тики 4 и 5 — разные ячейки → waypoint может отличаться (слежение).
        // (проверяем только что вызов не падает и даёт не-null)
        assertNotNull(wp(5))
    }

    @Test
    fun `Landing returns null (autopilot off, ship dissolves in zone)`() {
        // TD-81 (Landing Zone): во время Landing автопилот выключен — waypoint = null.
        val system = mockStarSystemWithStation("station_1", x = 500, y = 500)
        val wp = NpcNavigator.waypointFor(
            goal = NpcGoal.Landing("station_1", untilTick = 9999L),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertNull(wp)
    }

    // Helper: create empty mock SystemState
    @Test
    fun `Pursue returns target ship position`() {
        // TD-78 Step 6: Pursue ведёт к текущей позиции корабля-жертвы.
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Pursue("victim-1", untilTick = 999L),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemStateWithShip("victim-1", 300f, 400f),
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertEquals(Coordinates(300, 400), waypoint)
    }

    @Test
    fun `Pursue returns null when target gone`() {
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.Pursue("missing", untilTick = 999L),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 0
        )
        assertNull(waypoint)
    }

    private fun mockSystemState(): SystemState {
        return SystemState(
            systemId = "test-system",
            ships = emptyMap(),
            tick = 0,
            paused = true
        )
    }

    // Helper: create mock SystemState with one ship
    private fun mockSystemStateWithShip(shipId: String, x: Float, y: Float): SystemState {
        val ship = ShipInSpace(
            shipId = shipId,
            ship = mockShipInstance(),
            coordinates = Coordinates(x.toInt(), y.toInt()),
            velocity = Velocity.ZERO,
            fractionalAccum = Velocity((x - x.toInt()).toDouble(), (y - y.toInt()).toDouble())
        )
        return SystemState(
            systemId = "test-system",
            ships = mapOf(shipId to ship),
            tick = 0,
            paused = true
        )
    }

    // Helper: create empty mock StarSystem
    private fun mockStarSystem(): StarSystem {
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 1000,
            height = 1000,
            planets = emptyList(),
            jumpPoints = emptyList(),
            stations = emptyList(),
            asteroidFields = emptyList()
        )
    }

    // Helper: create mock StarSystem with one planet (fixed coordinates, no orbit)
    private fun mockStarSystemWithPlanet(id: String, x: Int, y: Int): StarSystem {
        val planet = Planet(
            id = id,
            name = id,
            type = PlanetType.ROCKY,
            coordinates = Coordinates(x, y),
            radius = 50,
            orbit = null,  // no orbit = fixed position
            facilities = emptyList(),
            moons = emptyList()
        )
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 1000,
            height = 1000,
            planets = listOf(planet),
            jumpPoints = emptyList(),
            stations = emptyList(),
            asteroidFields = emptyList()
        )
    }

    // Helper: create mock StarSystem with one station
    private fun mockStarSystemWithStation(id: String, x: Int, y: Int): StarSystem {
        val station = StationLocation(
            stationId = id,
            coordinates = Coordinates(x, y),
            radius = 30,
            orbit = null
        )
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 1000,
            height = 1000,
            planets = emptyList(),
            jumpPoints = emptyList(),
            stations = listOf(station),
            asteroidFields = emptyList()
        )
    }

    // Helper: create mock StarSystem with one planet that has one moon.
    // Planet at (1000, 1000); moon orbits it in a circle of radius 100, period 100 ticks.
    private fun mockStarSystemWithMoon(planetId: String, moonId: String): StarSystem {
        val moon = Moon(
            id = moonId,
            name = moonId,
            type = PlanetType.MOON,
            radius = 10,
            orbit = Orbit(
                centerX = 0.0,
                centerY = 0.0,
                radius = 100.0,
                periodTicks = 100L,
                phase0 = 0.0,
                clockwise = false
            )
        )
        val planet = Planet(
            id = planetId,
            name = planetId,
            type = PlanetType.ROCKY,
            coordinates = Coordinates(1000, 1000),
            radius = 50,
            orbit = null,  // fixed parent position
            facilities = emptyList(),
            moons = listOf(moon)
        )
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000,
            planets = listOf(planet),
            jumpPoints = emptyList(),
            stations = emptyList(),
            asteroidFields = emptyList()
        )
    }

    // Helper: create mock ShipInstance (minimal fields)
    private fun mockShipInstance(): ShipInstance {
        return ShipInstance(
            id = "test-ship-id",
            name = "Test Ship",
            templateId = "test-template",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50,
            fuel = 100.0,
            maxFuel = 100.0,
            cargoCapacity = 50,
            speed = 10,
            slots = emptyList()
        )
    }
}
