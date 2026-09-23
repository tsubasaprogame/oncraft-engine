package org.oncraft.ui.cli.handler

import org.oncraft.core.errors.Result
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.Route
import org.oncraft.ui.cli.CliContext
import org.oncraft.ui.cli.render.AnsiRenderer
import org.oncraft.ui.cli.render.GalaxyRenderer
import org.oncraft.ui.cli.render.StyledText

class GalaxyHandler(
    private val ctx: CliContext,
    private val savePlayerState: suspend () -> Unit,
    private val showMissionHint: suspend () -> Unit
) {

    suspend fun handleMap() {
        val ge = ctx.galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.galaxy_engine_not_available"))))
            return
        }
        if (!ensureGalaxyLoaded(ctx)) return
        val galaxy = ctx.currentGalaxy ?: return
        when (val state = ge.current()) {
            is Result.Success -> {
                println(AnsiRenderer.render(GalaxyRenderer.renderMap(galaxy, state.value, ctx.messages)))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(state.error.message ?: "")))
            }
        }
    }

    suspend fun handleGoto(target: String) {
        val ge = ctx.galaxyEngine ?: return
        val galaxy = ctx.currentGalaxy ?: run {
            println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.galaxy_not_loaded"))))
            return
        }
        val route = resolveRoute(galaxy, ge, target) ?: return
        when (val result = ge.travel(route.id)) {
            is Result.Success -> {
                val toSystem = galaxy.systems[route.toSystemId]?.name ?: route.toSystemId
                ctx.currentGalaxyFile = "milky_way.json"
                println(AnsiRenderer.render(StyledText.success(ctx.messages.get("cli.jump_success", toSystem, result.value.fuel))))
                savePlayerState()
                this.handleSystem()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    private suspend fun resolveRoute(galaxy: Galaxy, ge: GalaxyEngineAPI, target: String): Route? {
        val routes = (ge.availableRoutes() as? Result.Success)?.value ?: emptyList()
        val n = target.toIntOrNull()
        if (n != null) {
            if (n < 1 || n > routes.size) {
                println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.route_index_out_of_range", n, routes.size))))
                return null
            }
            return routes[n - 1]
        }
        val bySystem = routes.find { it.toSystemId == target }
        val byId = routes.find { it.id == target }
        val route = bySystem ?: byId
        if (route == null) {
            println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.route_not_found", target))))
            return null
        }
        return route
    }

    suspend fun handleSystem() {
        val ge = ctx.galaxyEngine ?: return
        val galaxy = ctx.currentGalaxy ?: return
        val state = (ge.current() as? Result.Success)?.value ?: return
        val body = (ge.currentCelestialBody() as? Result.Success)?.value

        if (body != null) {
            val system = (ge.currentSystem() as? Result.Success)?.value ?: return
            val rendered = GalaxyRenderer.renderPlanet(body, system, state, ctx.messages)
            println(AnsiRenderer.render(rendered))
            return
        }

        val session = ctx.systemSession
        if (session != null) {
            showSystemState(ctx, session)
            return
        }

        val system = (ge.currentSystem() as? Result.Success)?.value ?: return
        val routes = (ge.availableRoutes() as? Result.Success)?.value ?: emptyList()
        val rendered = GalaxyRenderer.renderSystem(galaxy, state, system, routes, ctx.messages)
        println(AnsiRenderer.render(rendered))
    }

    suspend fun handleLand(target: String) {
        val ge = ctx.galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] GalaxyEngine not available - use 'map' first"
            )))
            return
        }
        val galaxy = ctx.currentGalaxy ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] Galaxy not loaded - use 'map' first"
            )))
            return
        }
        val state = (ge.current() as? Result.Success)?.value ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] GalaxyEngine has no active state - use 'map' first"
            )))
            return
        }
        val system = galaxy.systems[state.currentSystemId] ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] System '${state.currentSystemId}' not found in galaxy"
            )))
            return
        }
        val n = target.toIntOrNull()
        val planetId: String = if (n != null) {
            if (n < 1 || n > system.planets.size) {
                println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.route_index_out_of_range", n, system.planets.size))))
                return
            }
            system.planets[n - 1].id
        } else {
            target
        }
        val session = ctx.systemSession
        if (session != null && !session.canLand(planetId)) {
            println(AnsiRenderer.render(StyledText.warning(
                ctx.messages.get("cli.land_too_far", planetId)
            )))
            return
        }
        when (val result = ge.land(planetId)) {
            is Result.Success -> {
                val displayName = (ge.currentCelestialBody() as? Result.Success)?.value?.name ?: planetId
                println(AnsiRenderer.render(StyledText.success(ctx.messages.get("cli.landing_success", displayName))))
                savePlayerState()
                this.handleSystem()
                showMissionHint()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    suspend fun handleTakeOff() {
        val ge = ctx.galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.warning(ctx.messages.get("cli.not_in_space"))))
            return
        }
        val state = (ge.current() as? Result.Success)?.value
        if (state == null) {
            println(AnsiRenderer.render(StyledText.error(
                "[takeoff] GalaxyEngine has no active state - use 'map' first"
            )))
            return
        }
        if (state.currentPlanetId == null) {
            println(AnsiRenderer.render(StyledText.warning(ctx.messages.get("cli.not_in_space"))))
            return
        }
        when (val result = ge.takeOff()) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(ctx.messages.get("cli.takeoff_success"))))
                savePlayerState()
                this.handleSystem()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    suspend fun handleVisit(target: String) {
        val ge = ctx.galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[visit] GalaxyEngine not available - use 'map' first"
            )))
            return
        }
        val body = (ge.currentCelestialBody() as? Result.Success)?.value ?: run {
            println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.not_on_planet"))))
            return
        }
        val n = target.toIntOrNull()
        val facility = if (n != null) {
            if (n < 1 || n > body.facilities.size) {
                println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.route_index_out_of_range", n, body.facilities.size))))
                return
            }
            body.facilities[n - 1]
        } else {
            body.facilities.find { it.id == target } ?: run {
                println(AnsiRenderer.render(StyledText.error(ctx.messages.get("cli.facility_not_found", target))))
                return
            }
        }
        when (val result = ge.enterFacility(facility.id)) {
            is Result.Success -> {
                println(AnsiRenderer.render(GalaxyRenderer.renderFacility(facility, body, ctx.messages)))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    suspend fun handleLeave() {
        val ge = ctx.galaxyEngine
        val currentFacility = ge?.let {
            (it.current() as? Result.Success)?.value?.currentFacilityId
        }

        if (currentFacility == null) {
            println(AnsiRenderer.render(StyledText.warning(ctx.messages.get("cli.not_in_facility"))))
            return
        }

        when (val result = ge.exitFacility()) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(ctx.messages.get("cli.return_to_planet"))))
                this.handleSystem()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }
}
