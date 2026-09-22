package org.oncraft.galaxy.model.validation

import org.oncraft.core.util.JsonUtil
import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.model.*
import org.oncraft.space.model.GalaxyCoordinates
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GalaxyValidatorTest {

    private fun createValidGalaxy(): Galaxy {
        return Galaxy(
            id = "test_galaxy",
            title = "Test Galaxy",
            startSystemId = "sol",
            startFuel = 20,
            systems = mapOf(
                "sol" to StarSystem(
                    id = "sol",
                    name = "Sol",
                    galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
                    planets = listOf(
                        Planet(
                            id = "earth",
                            name = "Earth",
                            type = PlanetType.HABITABLE,
                            population = 1000000000L,
                            coordinates = Coordinates(0, 0),
                            radius = 50,
                            facilities = listOf(
                                Facility(id = "spaceport", name = "Spaceport", type = FacilityType.SPACEPORT)
                            )
                        )
                    )
                ),
                "sirius" to StarSystem(
                    id = "sirius",
                    name = "Sirius",
                    galaxyCoordinates = GalaxyCoordinates(1.0, 0.0),
                    planets = listOf(
                        Planet(
                            id = "sirius_b",
                            name = "Sirius B",
                            type = PlanetType.ROCKY,
                            coordinates = Coordinates(0, 0),
                            radius = 50,
                            facilities = emptyList()
                        )
                    )
                )
            ),
            routes = listOf(
                Route(
                    id = "sol_sirius",
                    fromSystemId = "sol",
                    toSystemId = "sirius",
                    distance = 10.0,
                    fuelCost = 5
                ),
                Route(
                    id = "sirius_sol",
                    fromSystemId = "sirius",
                    toSystemId = "sol",
                    distance = 10.0,
                    fuelCost = 5
                )
            )
        )
    }

    @Test
    fun `valid galaxy has no errors and no warnings`() {
        val galaxy = createValidGalaxy()
        val report = GalaxyValidator().validate(galaxy)

        assertTrue(report.isValid)
        assertTrue(report.errors.isEmpty())
        assertTrue(report.warnings.isEmpty())
    }

    @Test
    fun `missing startSystemId produces error`() {
        val galaxy = createValidGalaxy().copy(startSystemId = "nonexistent")
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("startSystemId") && it.contains("not found") })
    }

    @Test
    fun `route with unknown fromSystemId produces error`() {
        val galaxy = createValidGalaxy().copy(
            routes = listOf(
                Route(
                    id = "bad_route",
                    fromSystemId = "unknown_system",
                    toSystemId = "sol",
                    distance = 10.0,
                    fuelCost = 5
                )
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("fromSystemId") && it.contains("not found") })
    }

    @Test
    fun `route with unknown toSystemId produces error`() {
        val galaxy = createValidGalaxy().copy(
            routes = listOf(
                Route(
                    id = "bad_route",
                    fromSystemId = "sol",
                    toSystemId = "unknown_system",
                    distance = 10.0,
                    fuelCost = 5
                )
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("toSystemId") && it.contains("not found") })
    }

    @Test
    fun `duplicate_route_id_produces_error`() {
        val galaxy = createValidGalaxy().copy(
            routes = listOf(
                Route("dup", "sol", "sirius", 10.0, 5),
                Route("dup", "sirius", "sol", 10.0, 5)
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("Duplicate route ids") })
    }

    @Test
    fun `duplicate_planet_id_in_system_produces_error`() {
        val galaxy = createValidGalaxy().copy(
            systems = mapOf(
                "sol" to StarSystem(
                    id = "sol",
                    name = "Sol",
                    galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
                    planets = listOf(
                        Planet("earth", "Earth", PlanetType.HABITABLE, coordinates = Coordinates(0, 0), radius = 50),
                        Planet("earth", "Earth Duplicate", PlanetType.ROCKY, coordinates = Coordinates(0, 0), radius = 50)
                    )
                )
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("duplicate planet ids") })
    }

    @Test
    fun `duplicate_facility_id_produces_error`() {
        val galaxy = createValidGalaxy().copy(
            systems = mapOf(
                "sol" to StarSystem(
                    id = "sol",
                    name = "Sol",
                    galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
                    planets = listOf(
                        Planet(
                            id = "earth",
                            name = "Earth",
                            type = PlanetType.HABITABLE,
                            coordinates = Coordinates(0, 0),
                            radius = 50,
                            facilities = listOf(
                                Facility("spaceport", "Spaceport 1", FacilityType.SPACEPORT),
                                Facility("spaceport", "Spaceport 2", FacilityType.SPACEPORT)
                            )
                        )
                    )
                )
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("duplicate facility ids") })
    }

    @Test
    fun `startFuel_zero_produces_error`() {
        val galaxy = createValidGalaxy().copy(startFuel = 0)
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("startFuel") && it.contains("> 0") })
    }

    @Test
    fun `fuelCost_zero_produces_error`() {
        val galaxy = createValidGalaxy().copy(
            routes = listOf(
                Route("bad_route", "sol", "sirius", 10.0, 0)
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        assertTrue(report.errors.any { it.contains("fuelCost") && it.contains("> 0") })
    }

    @Test
    fun `one_way_route_produces_warning`() {
        val galaxy = createValidGalaxy().copy(
            routes = listOf(
                Route("one_way", "sol", "sirius", 10.0, 5)
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertTrue(report.isValid)
        assertTrue(report.warnings.any { it.contains("one-way") })
    }

    @Test
    fun `unreachable_system_produces_warning`() {
        val galaxy = createValidGalaxy().copy(
            systems = mapOf(
                "sol" to StarSystem(id = "sol", name = "Sol", galaxyCoordinates = GalaxyCoordinates(0.0, 0.0)),
                "isolated" to StarSystem(id = "isolated", name = "Isolated", galaxyCoordinates = GalaxyCoordinates(99.0, 99.0))
            ),
            routes = listOf(
                Route("sol_sirius", "sol", "sol", 1.0, 1)
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertTrue(report.isValid)
        assertTrue(report.warnings.any { it.contains("Unreachable systems") && it.contains("isolated") })
    }

    @Test
    fun `habitable_with_population_zero_produces_warning`() {
        val galaxy = Galaxy(
            id = "test_galaxy",
            title = "Test Galaxy",
            startSystemId = "sol",
            startFuel = 20,
            systems = mapOf(
                "sol" to StarSystem(
                    id = "sol",
                    name = "Sol",
                    galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
                    planets = listOf(
                        Planet(
                            id = "empty_habitable",
                            name = "Empty Habitable",
                            type = PlanetType.HABITABLE,
                            population = 0L,
                            coordinates = Coordinates(0, 0),
                            radius = 50
                        )
                    )
                )
            ),
            routes = emptyList()
        )
        val report = GalaxyValidator().validate(galaxy)

        assertTrue(report.isValid)
        assertTrue(report.warnings.any { it.contains("HABITABLE") && it.contains("population=0") })
    }

    @Test
    fun `multiple_errors_collected_together`() {
        val galaxy = createValidGalaxy().copy(
            startSystemId = "missing",
            startFuel = 0,
            routes = listOf(
                Route("bad1", "unknown_from", "sol", 10.0, 0),
                Route("bad2", "sol", "unknown_to", -5.0, 5)
            )
        )
        val report = GalaxyValidator().validate(galaxy)

        assertFalse(report.isValid)
        // Should have multiple errors
        assertEquals(6, report.errors.size) // startSystemId, startFuel, fromSystemId, fuelCost, toSystemId, distance
    }
}
