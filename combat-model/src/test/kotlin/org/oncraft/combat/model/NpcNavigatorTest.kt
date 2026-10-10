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
    fun `FleeFrom returns point in opposite direction`() {
        val state = mockSystemStateWithShip("threat-1", x = 100f, y = 100f)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.FleeFrom("threat-1"),
            currentPosition = Coordinates(0, 0),
            systemState = state,
            systemMap = mockStarSystem(),
            tick = 0
        )
        // Должно быть направление от (100, 100) на расстояние 500
        assertNotNull(waypoint)
        assertTrue(waypoint!!.x < 0)  // уходит в отрицательном направлении
        assertTrue(waypoint.y < 0)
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
    fun `WaitAt returns null to stand still`() {
        // TD-79a: WaitAt = «стоять на месте», НЕ «лететь к объекту».
        // Раньше возвращались координаты объекта → NPC втыкался в цель.
        val system = mockStarSystemWithPlanet("wait-planet", x = 500, y = 600)
        val waypoint = NpcNavigator.waypointFor(
            goal = NpcGoal.WaitAt("wait-planet", untilTick = 1000),
            currentPosition = Coordinates(0, 0),
            systemState = mockSystemState(),
            systemMap = system,
            tick = 0
        )
        assertNull(waypoint)
    }

    // Helper: create empty mock SystemState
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
