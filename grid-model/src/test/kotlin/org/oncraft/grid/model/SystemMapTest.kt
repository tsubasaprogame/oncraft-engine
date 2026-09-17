package org.oncraft.grid.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates

class SystemMapTest {

    @Test
    fun create_with_all_fields() {
        val map = SystemMap(
            systemId = "sol",
            width = 1000,
            height = 1000,
            planets = listOf(
                PlanetLocation("earth", Coordinates(500, 500), 50)
            ),
            jumpPoints = listOf(
                JumpPoint("jp1", "alpha", Coordinates(100, 100), 20)
            ),
            stations = listOf(
                StationLocation("st1", Coordinates(200, 200), 30)
            ),
            asteroidFields = listOf(
                AsteroidField("af1", Coordinates(300, 300), 200, 2)
            )
        )
        assertEquals("sol", map.systemId)
        assertEquals(1000, map.width)
        assertEquals(1000, map.height)
        assertEquals(1, map.planets.size)
        assertEquals(1, map.jumpPoints.size)
        assertEquals(1, map.stations.size)
        assertEquals(1, map.asteroidFields.size)
    }

    @Test
    fun create_with_defaults() {
        val map = SystemMap(systemId = "sol")
        assertEquals("sol", map.systemId)
        assertEquals(1000, map.width)
        assertEquals(1000, map.height)
        assertTrue(map.planets.isEmpty())
        assertTrue(map.jumpPoints.isEmpty())
        assertTrue(map.stations.isEmpty())
        assertTrue(map.asteroidFields.isEmpty())
    }

    @Test
    fun contains_inside_returns_true() {
        val map = SystemMap(systemId = "sol", width = 100, height = 100)
        assertTrue(map.contains(0, 0))
        assertTrue(map.contains(50, 50))
        assertTrue(map.contains(99, 99))
    }

    @Test
    fun contains_outside_returns_false() {
        val map = SystemMap(systemId = "sol", width = 100, height = 100)
        assertFalse(map.contains(-1, 0))
        assertFalse(map.contains(0, -1))
        assertFalse(map.contains(100, 0))
        assertFalse(map.contains(0, 100))
        assertFalse(map.contains(100, 100))
    }

    @Test
    fun findPlanet_by_existing_id() {
        val map = SystemMap(
            systemId = "sol",
            planets = listOf(
                PlanetLocation("earth", Coordinates(500, 500), 50),
                PlanetLocation("mars", Coordinates(600, 600), 40)
            )
        )
        val found = map.findPlanet("earth")
        assertNotNull(found)
        assertEquals("earth", found!!.planetId)
    }

    @Test
    fun findPlanet_by_unknown_id_returns_null() {
        val map = SystemMap(
            systemId = "sol",
            planets = listOf(
                PlanetLocation("earth", Coordinates(500, 500), 50)
            )
        )
        assertNull(map.findPlanet("venus"))
    }

    @Test
    fun findJumpPoint_by_targetSystemId() {
        val map = SystemMap(
            systemId = "sol",
            jumpPoints = listOf(
                JumpPoint("jp1", "alpha", Coordinates(100, 100), 20),
                JumpPoint("jp2", "beta", Coordinates(200, 200), 20)
            )
        )
        val found = map.findJumpPoint("beta")
        assertNotNull(found)
        assertEquals("beta", found!!.targetSystemId)
        assertEquals("jp2", found.id)
    }

    @Test
    fun findJumpPoint_by_unknown_target_returns_null() {
        val map = SystemMap(
            systemId = "sol",
            jumpPoints = listOf(
                JumpPoint("jp1", "alpha", Coordinates(100, 100), 20)
            )
        )
        assertNull(map.findJumpPoint("gamma"))
    }

    @Test
    fun findStation_by_existing_id() {
        val map = SystemMap(
            systemId = "sol",
            stations = listOf(
                StationLocation("st1", Coordinates(200, 200), 30),
                StationLocation("st2", Coordinates(300, 300), 30)
            )
        )
        val found = map.findStation("st2")
        assertNotNull(found)
        assertEquals("st2", found!!.stationId)
    }

    @Test
    fun findStation_by_unknown_id_returns_null() {
        val map = SystemMap(
            systemId = "sol",
            stations = listOf(
                StationLocation("st1", Coordinates(200, 200), 30)
            )
        )
        assertNull(map.findStation("st99"))
    }

    @Test
    fun blank_systemId_throws() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            SystemMap(systemId = "")
        }
        assertEquals("systemId must not be blank", ex.message)
    }

    @Test
    fun blank_systemId_with_spaces_throws() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            SystemMap(systemId = "   ")
        }
        assertEquals("systemId must not be blank", ex.message)
    }

    @Test
    fun width_zero_throws() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            SystemMap(systemId = "sol", width = 0)
        }
        assertEquals("width must be > 0", ex.message)
    }

    @Test
    fun width_negative_throws() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            SystemMap(systemId = "sol", width = -1)
        }
        assertEquals("width must be > 0", ex.message)
    }

    @Test
    fun height_zero_throws() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            SystemMap(systemId = "sol", height = 0)
        }
        assertEquals("height must be > 0", ex.message)
    }

    @Test
    fun height_negative_throws() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            SystemMap(systemId = "sol", height = -1)
        }
        assertEquals("height must be > 0", ex.message)
    }
}
