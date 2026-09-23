package org.oncraft.galaxy.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.model.*
import org.oncraft.space.model.GalaxyCoordinates

object TestFixtures {

    fun makeTestGalaxy(): Galaxy {
        val sol = StarSystem(
            id = "sol",
            name = "Solar System",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            description = "Home system",
            planets = listOf(
                Planet(
                    id = "earth",
                    name = "Earth",
                    type = PlanetType.HABITABLE,
                    description = "Homeworld of humanity",
                    population = 8_000_000_000L,
                    coordinates = Coordinates(0, 0),
                    radius = 50,
                    facilities = listOf(
                        Facility("earth_spaceport", "Earth Spaceport", FacilityType.SPACEPORT),
                        Facility("earth_market", "Grand Bazaar", FacilityType.MARKET),
                        Facility("earth_government", "Earth Council", FacilityType.GOVERNMENT),
                        Facility("earth_bar", "The Drunken Pilot", FacilityType.BAR),
                        Facility("earth_shipyard", "Orbital Shipyards", FacilityType.SHIPYARD),
                        Facility("earth_bank", "Earth Bank", FacilityType.BANK)
                    )
                ),
                Planet(
                    id = "mars",
                    name = "Mars",
                    type = PlanetType.DESERT,
                    description = "The Red Planet",
                    coordinates = Coordinates(0, 0),
                    radius = 50,
                    facilities = listOf(
                        Facility("mars_shipyard", "Mars Shipyards", FacilityType.SHIPYARD),
                        Facility("mars_bar", "Red Dust Bar", FacilityType.BAR)
                    )
                ),
                Planet(
                    id = "jupiter",
                    name = "Jupiter",
                    type = PlanetType.GAS_GIANT,
                    description = "Gas giant",
                    coordinates = Coordinates(0, 0),
                    radius = 50,
                    facilities = listOf(
                        Facility("jupiter_hospital", "Jupiter Hospital", FacilityType.HOSPITAL)
                    )
                )
            )
        )

        val alphaCentauri = StarSystem(
            id = "alpha_centauri",
            name = "Alpha Centauri",
            galaxyCoordinates = GalaxyCoordinates(4.0, 0.0),
            description = "Nearest star system",
            planets = listOf(
                Planet(
                    id = "ac2",
                    name = "Alpha Cen II",
                    type = PlanetType.HABITABLE,
                    description = "Twin world",
                    coordinates = Coordinates(0, 0),
                    radius = 50,
                    facilities = listOf(
                        Facility("ac2_spaceport", "Alpha Cen II Spaceport", FacilityType.SPACEPORT),
                        Facility("ac2_market", "Alpha Market", FacilityType.MARKET),
                        Facility("ac2_bar", "The Drunken Star", FacilityType.BAR)
                    )
                )
            )
        )

        val routes = listOf(
            Route("sol_to_ac", "sol", "alpha_centauri", 4.0, 2),
            Route("ac_to_sol", "alpha_centauri", "sol", 4.0, 2)
        )

        return Galaxy(
            id = "test_galaxy",
            title = "Test Galaxy",
            startSystemId = "sol",
            startFuel = 20,
            systems = mapOf("sol" to sol, "alpha_centauri" to alphaCentauri),
            routes = routes
        )
    }

    fun makeTestEngine(): Pair<GalaxyEngine, Galaxy> {
        val engine = GalaxyEngine()
        val galaxy = makeTestGalaxy()
        return Pair(engine, galaxy)
    }
}
