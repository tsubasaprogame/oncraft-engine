package org.oncraft.ui.cli.render

import org.oncraft.galaxy.model.*
import org.oncraft.i18n.Messages
import org.oncraft.space.model.CelestialBody

object GalaxyRenderer {

    private const val WIDTH = 50

    fun renderMap(galaxy: Galaxy, state: GalaxyState, messages: Messages): StyledLines {
        val lines = mutableListOf<StyledText>()
        lines += boxHeader(messages.get("galaxy.title", galaxy.title))

        lines += StyledText.normal("")
        lines += StyledText.of(messages.get("galaxy.current_system", state.currentSystemId), Style.SUBHEADER)
        lines += StyledText.of(messages.get("galaxy.fuel_with_value", state.fuel), Style.SUBHEADER)

        lines += StyledText.normal("")
        lines += StyledText.normal(messages.get("galaxy.systems"))

        for ((id, system) in galaxy.systems) {
            val marker = when {
                id == state.currentSystemId -> "[*]"
                id in state.visitedSystemIds -> "[ ]"
                else -> "[?]"
            }
            val markerStyle = when {
                id == state.currentSystemId -> Style.CURRENT
                id in state.visitedSystemIds -> Style.VISITED
                else -> Style.UNVISITED
            }
            val coord = "(${system.galaxyCoordinates.x}, ${system.galaxyCoordinates.y})"
            val line = "    $marker ${system.name.padEnd(24)}$coord   ${system.starClass}"
            lines += StyledText.of(line, markerStyle)
        }

        val routes = galaxy.routes.filter { it.fromSystemId == state.currentSystemId }
        if (routes.isNotEmpty()) {
            lines += StyledText.normal("")
            lines += StyledText.normal(messages.get("galaxy.routes_from", state.currentSystemId))
            routes.forEachIndexed { index, route ->
                val toSystem = galaxy.systems[route.toSystemId]?.name ?: route.toSystemId
                val line = "    ${index + 1}. -> ${toSystem.padEnd(20)} (${route.distance} ly, ${messages.get("galaxy.fuel_with_value", route.fuelCost)})"
                lines += StyledText.of(line, Style.ROUTE)
            }
        }

        lines += StyledText.normal("")
        lines += StyledText.normal(messages.get("galaxy.commands_map"))
        return lines
    }

    fun renderSystem(galaxy: Galaxy, state: GalaxyState, system: StarSystem, routes: List<Route>, messages: Messages): StyledLines {
        val lines = mutableListOf<StyledText>()
        lines += boxHeader(messages.get("galaxy.system_title", system.name))

        lines += StyledText.normal("")
        lines += StyledText.of(messages.get("galaxy.star_class", system.starClass), Style.PARAM)
        lines += StyledText.of("${system.name} (${system.galaxyCoordinates.x}, ${system.galaxyCoordinates.y})", Style.PARAM)

        if (system.planets.isNotEmpty()) {
            lines += StyledText.normal("")
            lines += StyledText.normal(messages.get("galaxy.planets"))
            system.planets.forEach { planet ->
                val typeStr = messages.get("galaxy.planet_type.${planet.type.name.lowercase()}")
                val popStr = formatPopulation(planet.population)
                val line = "    (o) ${planet.name.padEnd(20)}$typeStr, $popStr"
                lines += StyledText.of(line, Style.PLANET)
            }
        }

        if (routes.isNotEmpty()) {
            lines += StyledText.normal("")
            lines += StyledText.normal(messages.get("galaxy.routes"))
            routes.forEachIndexed { index, route ->
                val toSystem = galaxy.systems[route.toSystemId]?.name ?: route.toSystemId
                val line = "    ${index + 1}. -> ${toSystem.padEnd(20)} (${route.distance} ly, ${messages.get("galaxy.fuel_with_value", route.fuelCost)})"
                lines += StyledText.of(line, Style.ROUTE)
            }
        }

        lines += StyledText.normal("")
        lines += StyledText.normal(messages.get("galaxy.commands_system"))
        return lines
    }

    fun renderPlanet(body: CelestialBody, system: StarSystem, state: GalaxyState, messages: Messages): StyledLines {
        val lines = mutableListOf<StyledText>()
        lines += boxHeader(messages.get("galaxy.planet_title", body.name))

        lines += StyledText.normal("")
        if (body.description.isNotBlank()) {
            lines += StyledText.normal("  ${body.description}")
        }
        val typeStr = messages.get("galaxy.planet_type.${body.type.name.lowercase()}")
        val popStr = formatPopulation(body.population)
        lines += StyledText.normal("  $typeStr, $popStr")

        if (body.facilities.isNotEmpty()) {
            lines += StyledText.normal("")
            lines += StyledText.normal(messages.get("galaxy.facilities"))
            body.facilities.forEachIndexed { index, facility ->
                val line = "    ${index + 1}. ${facility.name.padEnd(24)}[${facility.type}]"
                lines += StyledText.of(line, Style.FACILITY)
            }
        } else {
            lines += StyledText.normal("")
            lines += StyledText.normal(messages.get("galaxy.facilities"))
            lines += StyledText.normal("    ${messages.get("galaxy.no_facilities")}")
        }

        lines += StyledText.normal("")
        lines += StyledText.normal(messages.get("galaxy.commands_planet"))
        return lines
    }

    fun renderFacility(facility: Facility, body: CelestialBody, messages: Messages): StyledLines {
        val lines = mutableListOf<StyledText>()
        lines += boxHeader(facility.name)

        lines += StyledText.normal("")
        if (facility.description.isNotBlank()) {
            lines += StyledText.normal("  ${facility.description}")
        } else {
            lines += StyledText.normal("  ${messages.get("facility.desc.${facility.type.name.lowercase()}")}")
        }

        lines += StyledText.normal("")
        lines += StyledText.subheader("  ${messages.get("galaxy.facility_here")}")
        val itemsStr = messages.get("facility.items.${facility.type.name.lowercase()}")
        itemsStr.split(",").map { it.trim() }.forEach { item ->
            lines += StyledText.normal("    - $item")
        }

        lines += StyledText.normal("")
        lines += StyledText.warning(messages.get("galaxy.coming_soon"))

        lines += StyledText.normal("")
        lines += StyledText.normal(messages.get("galaxy.commands_facility"))
        return lines
    }

    // ---- private helpers ----

    private fun line(): String = "+" + "=".repeat(WIDTH - 2) + "+"

    private fun center(text: String, width: Int = WIDTH): String {
        val inner = width - 2
        if (text.length >= inner) return "| " + text.take(inner - 2) + " |"
        val padLeft = (inner - text.length) / 2
        val padRight = inner - text.length - padLeft
        return "|" + " ".repeat(padLeft) + text + " ".repeat(padRight) + "|"
    }

    private fun boxHeader(title: String): StyledLines = listOf(
        StyledText.header(line()),
        StyledText.header(center(title)),
        StyledText.header(line())
    )

    private fun formatPopulation(n: Long): String = when {
        n >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1fB", n / 1_000_000_000.0)
        n >= 1_000_000     -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
        n >= 1_000         -> String.format(java.util.Locale.US, "%.1fK", n / 1_000.0)
        else               -> n.toString()
    }
}
