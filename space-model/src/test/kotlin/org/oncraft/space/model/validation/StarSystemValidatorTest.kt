package org.oncraft.space.model.validation

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Planet
import org.oncraft.space.model.PlanetType
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class StarSystemValidatorTest {

    private val validator = StarSystemValidator()

    private fun minimalSystem(
        planets: List<Planet> = emptyList(),
        jumpPoints: List<JumpPoint> = emptyList(),
        stations: List<StationLocation> = emptyList()
    ): StarSystem = StarSystem(
        id = "test",
        planets = planets,
        jumpPoints = jumpPoints,
        stations = stations
    )

    @Test
    fun empty_system_no_issues() {
        val report = validator.validate(minimalSystem())
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun valid_system_no_issues() {
        val report = validator.validate(minimalSystem(
            planets = listOf(
                Planet(id = "earth", name = "Earth"),
                Planet(id = "mars", name = "Mars")
            )
        ))
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun duplicate_planet_id_is_error() {
        val report = validator.validate(minimalSystem(
            planets = listOf(
                Planet(id = "earth"),
                Planet(id = "earth")
            )
        ))
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
    }

    @Test
    fun duplicate_moon_id_is_error() {
        val report = validator.validate(minimalSystem(
            planets = listOf(
                Planet(id = "p1", moons = listOf(Moon(id = "m1"))),
                Planet(id = "p2", moons = listOf(Moon(id = "m1")))
            )
        ))
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
    }

    @Test
    fun duplicate_facility_id_is_error() {
        val report = validator.validate(minimalSystem(
            planets = listOf(
                Planet(id = "p1", facilities = listOf(
                    Facility(id = "f1", name = "F1", type = FacilityType.SPACEPORT)
                )),
                Planet(id = "p2", facilities = listOf(
                    Facility(id = "f1", name = "F1", type = FacilityType.MARKET)
                ))
            )
        ))
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
    }

    @Test
    fun duplicate_jump_point_id_is_error() {
        val report = validator.validate(minimalSystem(
            jumpPoints = listOf(
                JumpPoint(id = "jp1", targetSystemId = "a", coordinates = Coordinates(0,0)),
                JumpPoint(id = "jp1", targetSystemId = "b", coordinates = Coordinates(1,1))
            )
        ))
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
    }

    @Test
    fun duplicate_station_id_is_error() {
        val report = validator.validate(minimalSystem(
            stations = listOf(
                StationLocation(stationId = "s1", coordinates = Coordinates(0,0)),
                StationLocation(stationId = "s1", coordinates = Coordinates(1,1))
            )
        ))
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
    }
}
