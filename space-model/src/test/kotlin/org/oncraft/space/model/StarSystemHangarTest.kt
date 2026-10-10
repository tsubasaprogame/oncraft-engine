package org.oncraft.space.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates

/**
 * TD-79b: правило «объект имеет ангар ⟺ есть facility типа SPACEPORT».
 */
class StarSystemHangarTest {

    private fun facility(id: String, type: FacilityType) =
        Facility(id = id, name = id, type = type)

    @Test
    fun `planet with spaceport has hangar`() {
        val planet = Planet(
            id = "earth",
            name = "Earth",
            facilities = listOf(facility("earth_spaceport", FacilityType.SPACEPORT))
        )
        val system = StarSystem(id = "sol", name = "Sol", planets = listOf(planet))

        assertTrue(system.hasHangar("earth"))
        assertEquals(listOf("earth"), system.hangarObjectIds())
    }

    @Test
    fun `planet without spaceport has no hangar`() {
        val planet = Planet(
            id = "mars",
            name = "Mars",
            facilities = listOf(facility("mars_bar", FacilityType.BAR))
        )
        val system = StarSystem(id = "sol", name = "Sol", planets = listOf(planet))

        assertFalse(system.hasHangar("mars"))
        assertTrue(system.hangarObjectIds().isEmpty())
    }

    @Test
    fun `moon with spaceport has hangar`() {
        val moon = Moon(
            id = "luna",
            name = "Luna",
            facilities = listOf(facility("luna_spaceport", FacilityType.SPACEPORT))
        )
        val planet = Planet(id = "earth", name = "Earth", moons = listOf(moon))
        val system = StarSystem(id = "sol", name = "Sol", planets = listOf(planet))

        assertTrue(system.hasHangar("luna"))
        assertEquals(listOf("luna"), system.hangarObjectIds())
    }

    @Test
    fun `station is a hangar by definition`() {
        val station = StationLocation("station_1", Coordinates(0, 0))
        val system = StarSystem(id = "sol", name = "Sol", stations = listOf(station))

        assertTrue(system.hasHangar("station_1"), "Station is a spaceport by definition")
        assertTrue(system.facilitiesOf("station_1").isEmpty())
        assertEquals(listOf("station_1"), system.hangarObjectIds())
    }

    @Test
    fun `hangarObjectIds combines stations and spaceport objects`() {
        val station = StationLocation("station_1", Coordinates(0, 0))
        val earth = Planet(
            id = "earth",
            name = "Earth",
            facilities = listOf(facility("earth_spaceport", FacilityType.SPACEPORT))
        )
        val mars = Planet(
            id = "mars",
            name = "Mars",
            facilities = listOf(facility("mars_bar", FacilityType.BAR))
        )
        val system = StarSystem(
            id = "sol", name = "Sol",
            stations = listOf(station),
            planets = listOf(earth, mars)
        )

        assertEquals(listOf("station_1", "earth"), system.hangarObjectIds())
    }
}
