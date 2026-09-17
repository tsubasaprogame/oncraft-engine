package org.oncraft.ui.cli.render

import org.oncraft.galaxy.model.*
import org.oncraft.i18n.MessagesRegistry
import kotlin.test.Test
import kotlin.test.assertTrue

class GalaxyRendererTest {

    private fun makeTestGalaxy(): Galaxy {
        val sol = StarSystem(
            id = "sol",
            name = "Solar System",
            coordinates = Coordinates(0.0, 0.0),
            description = "Home system",
            starClass = "G",
            planets = listOf(
                Planet("earth", "Earth", PlanetType.HABITABLE, "Homeworld of humanity", 8_000_000_000L, listOf(
                    Facility("earth_spaceport", "Earth Spaceport", FacilityType.SPACEPORT),
                    Facility("earth_market", "Grand Bazaar", FacilityType.MARKET),
                    Facility("earth_government", "Earth Council", FacilityType.GOVERNMENT),
                    Facility("earth_bar", "The Drunken Pilot", FacilityType.BAR),
                    Facility("earth_shipyard", "Orbital Shipyards", FacilityType.SHIPYARD)
                )),
                Planet("mars", "Mars", PlanetType.DESERT, "The Red Planet", 0L, emptyList()),
                Planet("jupiter", "Jupiter", PlanetType.GAS_GIANT, "Gas giant", 0L, emptyList())
            )
        )
        val tauCeti = StarSystem(
            id = "tau_ceti",
            name = "Tau Ceti",
            coordinates = Coordinates(2.0, 5.0),
            description = "Quiet star",
            starClass = "K",
            planets = emptyList()
        )
        return Galaxy(
            id = "milky_way",
            title = "Milky Way",
            startSystemId = "sol",
            startFuel = 20,
            systems = mapOf("sol" to sol, "tau_ceti" to tauCeti),
            routes = listOf(
                Route("sol_to_tau", "sol", "tau_ceti", 5.4, 3)
            )
        )
    }

    private fun stripAnsi(s: String): String =
        s.replace(Regex("\u001B\\[[;\\d]*m"), "")

    private val messages = MessagesRegistry.forLocale("en")

    @Test
    fun `renderMap contains box header`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val lines = GalaxyRenderer.renderMap(galaxy, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("+="))
        assertTrue(text.contains("Galaxy: Milky Way"))
    }

    @Test
    fun `renderMap contains current system marker`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val lines = GalaxyRenderer.renderMap(galaxy, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("[*] Solar System"))
    }

    @Test
    fun `renderMap contains unvisited marker`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val lines = GalaxyRenderer.renderMap(galaxy, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("[?] Tau Ceti"))
    }

    @Test
    fun `renderMap contains fuel`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val lines = GalaxyRenderer.renderMap(galaxy, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("Fuel: 20"))
    }

    @Test
    fun `renderMap contains routes`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val lines = GalaxyRenderer.renderMap(galaxy, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("->"))
        assertTrue(text.contains("Tau Ceti"))
    }

    @Test
    fun `renderSystem contains header and planets`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val system = galaxy.systems["sol"]!!
        val routes = galaxy.routes.filter { it.fromSystemId == "sol" }
        val lines = GalaxyRenderer.renderSystem(galaxy, state, system, routes, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("System: Solar System"))
        assertTrue(text.contains("(o) Earth"))
        assertTrue(text.contains("(o) Mars"))
        assertTrue(text.contains("(o) Jupiter"))
    }

    @Test
    fun `renderSystem contains planet type`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", null, null, 20, setOf("sol"))
        val system = galaxy.systems["sol"]!!
        val routes = galaxy.routes.filter { it.fromSystemId == "sol" }
        val lines = GalaxyRenderer.renderSystem(galaxy, state, system, routes, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("habitable"))
        assertTrue(text.contains("desert"))
        assertTrue(text.contains("gas_giant"))
    }

    @Test
    fun `renderPlanet contains header and facilities`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", "earth", null, 20, setOf("sol"))
        val system = galaxy.systems["sol"]!!
        val planet = system.planets[0]
        val lines = GalaxyRenderer.renderPlanet(planet, system, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("Planet: Earth"))
        assertTrue(text.contains("1. Earth Spaceport"))
        assertTrue(text.contains("[SPACEPORT]"))
        assertTrue(text.contains("2. Grand Bazaar"))
    }

    @Test
    fun `renderPlanet with empty facilities`() {
        val galaxy = makeTestGalaxy()
        val state = GalaxyState.Active("milky_way", "sol", "mars", null, 20, setOf("sol"))
        val system = galaxy.systems["sol"]!!
        val planet = system.planets[1]
        val lines = GalaxyRenderer.renderPlanet(planet, system, state, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("Planet: Mars"))
        assertTrue(text.contains("(no facilities available)"))
    }

    @Test
    fun `renderFacility SPACEPORT`() {
        val planet = Planet("earth", "Earth", PlanetType.HABITABLE)
        val facility = Facility("earth_spaceport", "Earth Spaceport", FacilityType.SPACEPORT)
        val lines = GalaxyRenderer.renderFacility(facility, planet, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("Spaceport"))
        assertTrue(text.contains("refuel") || text.contains("заправиться"))
        assertTrue(text.contains("[Coming soon]"))
    }

    @Test
    fun `renderFacility MARKET`() {
        val planet = Planet("earth", "Earth", PlanetType.HABITABLE)
        val facility = Facility("earth_market", "Grand Bazaar", FacilityType.MARKET)
        val lines = GalaxyRenderer.renderFacility(facility, planet, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("Market") || text.contains("Bazaar"))
        assertTrue(text.contains("trade goods") || text.contains("торговать товарами"))
        assertTrue(text.contains("[Coming soon]"))
    }

    @Test
    fun `renderFacility with custom description`() {
        val planet = Planet("earth", "Earth", PlanetType.HABITABLE)
        val facility = Facility("custom", "Custom", FacilityType.BAR, description = "My custom bar text")
        val lines = GalaxyRenderer.renderFacility(facility, planet, messages)
        val rendered = AnsiRenderer.render(lines)
        val text = stripAnsi(rendered)
        assertTrue(text.contains("My custom bar text"))
        assertTrue(text.contains("hear rumors") || text.contains("услышать слухи"))
    }
}
