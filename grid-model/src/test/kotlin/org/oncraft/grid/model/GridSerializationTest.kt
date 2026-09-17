package org.oncraft.grid.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates

class GridSerializationTest {

    private val mapper: ObjectMapper = jacksonObjectMapper()

    @Test
    fun systemMap_roundtrip() {
        val original = SystemMap(
            systemId = "sol",
            width = 800,
            height = 600,
            planets = listOf(
                PlanetLocation("earth", Coordinates(400, 300), 50)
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
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<SystemMap>(json)
        assertEquals(original.systemId, restored.systemId)
        assertEquals(original.width, restored.width)
        assertEquals(original.height, restored.height)
        assertEquals(original.planets.size, restored.planets.size)
        assertEquals(original.jumpPoints.size, restored.jumpPoints.size)
        assertEquals(original.stations.size, restored.stations.size)
        assertEquals(original.asteroidFields.size, restored.asteroidFields.size)
    }

    @Test
    fun systemMap_with_defaults_roundtrip() {
        val original = SystemMap(systemId = "sol")
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<SystemMap>(json)
        assertEquals("sol", restored.systemId)
        assertEquals(1000, restored.width)
        assertEquals(1000, restored.height)
        assertTrue(restored.planets.isEmpty())
        assertTrue(restored.jumpPoints.isEmpty())
        assertTrue(restored.stations.isEmpty())
        assertTrue(restored.asteroidFields.isEmpty())
    }

    @Test
    fun planetLocation_roundtrip() {
        val original = PlanetLocation("earth", Coordinates(400, 300), 50)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<PlanetLocation>(json)
        assertEquals("earth", restored.planetId)
        assertEquals(400, restored.coordinates.x)
        assertEquals(300, restored.coordinates.y)
        assertEquals(50, restored.radius)
    }

    @Test
    fun planetLocation_with_default_radius() {
        val original = PlanetLocation("mars", Coordinates(600, 600))
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<PlanetLocation>(json)
        assertEquals("mars", restored.planetId)
        assertEquals(600, restored.coordinates.x)
        assertEquals(600, restored.coordinates.y)
        assertEquals(50, restored.radius)
    }

    @Test
    fun jumpPoint_roundtrip() {
        val original = JumpPoint("jp1", "alpha", Coordinates(100, 100), 20)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<JumpPoint>(json)
        assertEquals("jp1", restored.id)
        assertEquals("alpha", restored.targetSystemId)
        assertEquals(100, restored.coordinates.x)
        assertEquals(100, restored.coordinates.y)
        assertEquals(20, restored.radius)
    }

    @Test
    fun jumpPoint_with_default_radius() {
        val original = JumpPoint("jp2", "beta", Coordinates(200, 200))
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<JumpPoint>(json)
        assertEquals("jp2", restored.id)
        assertEquals("beta", restored.targetSystemId)
        assertEquals(20, restored.radius)
    }

    @Test
    fun stationLocation_roundtrip() {
        val original = StationLocation("st1", Coordinates(200, 200), 30)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<StationLocation>(json)
        assertEquals("st1", restored.stationId)
        assertEquals(200, restored.coordinates.x)
        assertEquals(200, restored.coordinates.y)
        assertEquals(30, restored.radius)
    }

    @Test
    fun stationLocation_with_default_radius() {
        val original = StationLocation("st2", Coordinates(300, 300))
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<StationLocation>(json)
        assertEquals("st2", restored.stationId)
        assertEquals(300, restored.coordinates.x)
        assertEquals(300, restored.coordinates.y)
        assertEquals(30, restored.radius)
    }

    @Test
    fun asteroidField_roundtrip() {
        val original = AsteroidField("af1", Coordinates(300, 300), 200, 2)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<AsteroidField>(json)
        assertEquals("af1", restored.id)
        assertEquals(300, restored.center.x)
        assertEquals(300, restored.center.y)
        assertEquals(200, restored.radius)
        assertEquals(2, restored.dangerLevel)
    }

    @Test
    fun asteroidField_with_defaults() {
        val original = AsteroidField("af2", Coordinates(500, 500))
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<AsteroidField>(json)
        assertEquals("af2", restored.id)
        assertEquals(500, restored.center.x)
        assertEquals(500, restored.center.y)
        assertEquals(200, restored.radius)
        assertEquals(1, restored.dangerLevel)
    }
}
