package org.oncraft.galaxy.engine

import org.oncraft.core.errors.Result
import org.oncraft.core.errors.OnCraftError
import org.oncraft.galaxy.model.*
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.SystemJumpedEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.event.model.PlanetTookOffEvent
import org.oncraft.event.model.FacilityEnteredEvent
import org.oncraft.event.model.FacilityLeftEvent
import org.oncraft.space.model.CelestialBody
import org.oncraft.space.model.Moon

class GalaxyEngine(
    private val eventBus: EventBus? = null
) : GalaxyEngineAPI {

    private var currentGalaxy: Galaxy? = null
    private var currentState: GalaxyState? = null

    private fun requireState(): GalaxyState {
        return currentState ?: throw OnCraftError.GalaxyError("No galaxy started")
    }

    private fun requireGalaxy(): Galaxy {
        return currentGalaxy ?: throw OnCraftError.GalaxyError("No galaxy loaded")
    }

    private fun findLandable(system: StarSystem, id: String): CelestialBody? {
        system.planets.find { it.id == id }?.let { return it }
        system.planets.forEach { p ->
            p.moons.find { it.id == id }?.let { return it }
        }
        return null
    }

    override suspend fun start(galaxy: Galaxy): Result<GalaxyState> {
        val state = GalaxyState.Active(
            galaxyId = galaxy.id,
            currentSystemId = galaxy.startSystemId,
            currentPlanetId = null,
            currentFacilityId = null,
            fuel = galaxy.startFuel,
            visitedSystemIds = setOf(galaxy.startSystemId)
        )
        currentGalaxy = galaxy
        currentState = state
        return Result.Success(state)
    }

    override suspend fun current(): Result<GalaxyState> {
        return try {
            Result.Success(requireState())
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override fun matchesLocation(locationId: String): Boolean {
        val state = currentState ?: return false
        return when {
            locationId.startsWith("facility:") ->
                state.currentFacilityId == locationId.substringAfter(':')
            locationId.startsWith("system:") ->
                state.currentSystemId == locationId.substringAfter(':')
            else -> false
        }
    }

    override suspend fun galaxy(): Result<Galaxy> {
        return try {
            Result.Success(requireGalaxy())
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun currentSystem(): Result<StarSystem> {
        return try {
            val state = requireState()
            val galaxy = requireGalaxy()
            val system = galaxy.systems[state.currentSystemId]
                ?: throw OnCraftError.SystemNotFound("System ${state.currentSystemId} not found in galaxy ${galaxy.id}")
            Result.Success(system)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun currentCelestialBody(): Result<CelestialBody?> {
        return try {
            val state = requireState()
            val planetId = state.currentPlanetId
            if (planetId == null) return Result.Success(null)
            val system = currentSystem().getOrThrow()
            val body = findLandable(system, planetId)
                ?: throw OnCraftError.PlanetNotFound("Celestial body $planetId not found in system ${system.id}")
            Result.Success(body)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun availableRoutes(): Result<List<Route>> {
        return try {
            val state = requireState()
            val galaxy = requireGalaxy()
            Result.Success(galaxy.routes.filter { it.fromSystemId == state.currentSystemId })
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun travel(routeId: String, tick: Long): Result<GalaxyState> {
        return try {
            val state = requireState()
            val galaxy = requireGalaxy()
            val route = galaxy.routes.find { it.id == routeId }
                ?: throw OnCraftError.RouteNotFound("Route $routeId not found")

            if (route.fromSystemId != state.currentSystemId) {
                throw OnCraftError.WrongLocation("Route $routeId goes from ${route.fromSystemId}, but you are in ${state.currentSystemId}")
            }

            if (state.fuel < route.fuelCost) {
                throw OnCraftError.NotEnoughFuel("Need $route.fuelCost fuel, have ${state.fuel}")
            }

            val newState = GalaxyState.Active(
                galaxyId = state.galaxyId,
                currentSystemId = route.toSystemId,
                currentPlanetId = null,
                currentFacilityId = null,
                fuel = state.fuel - route.fuelCost,
                visitedSystemIds = state.visitedSystemIds + route.toSystemId
            )
            currentState = newState

            eventBus?.publish(SystemJumpedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                fromSystemId = state.currentSystemId,
                toSystemId = route.toSystemId,
                fuelCost = route.fuelCost,
                fuelLeft = newState.fuel
            ))

            Result.Success(newState)
        } catch (e: OnCraftError.GalaxyError) {
            Result.Failure(e)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun refuel(): Result<GalaxyState> {
        return try {
            val state = requireState()
            val galaxy = requireGalaxy()
            val newState = GalaxyState.Active(
                galaxyId = state.galaxyId,
                currentSystemId = state.currentSystemId,
                currentPlanetId = state.currentPlanetId,
                currentFacilityId = state.currentFacilityId,
                fuel = galaxy.startFuel,
                visitedSystemIds = state.visitedSystemIds
            )
            currentState = newState
            Result.Success(newState)
        } catch (e: OnCraftError.GalaxyError) {
            Result.Failure(e)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun land(planetId: String, tick: Long): Result<GalaxyState> {
        return try {
            val state = requireState()

            if (state.currentPlanetId != null) {
                throw OnCraftError.WrongLocation("Already on planet ${state.currentPlanetId}")
            }

            val system = currentSystem().getOrThrow()
            val body = findLandable(system, planetId)
                ?: throw OnCraftError.PlanetNotFound("Celestial body $planetId not found in system ${system.id}")

            val newState = GalaxyState.Active(
                galaxyId = state.galaxyId,
                currentSystemId = state.currentSystemId,
                currentPlanetId = planetId,
                currentFacilityId = null,
                fuel = state.fuel,
                visitedSystemIds = state.visitedSystemIds
            )
            currentState = newState

            eventBus?.publish(PlanetLandedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                systemId = state.currentSystemId,
                planetId = planetId,
                planetName = body.name
            ))

            Result.Success(newState)
        } catch (e: OnCraftError.GalaxyError) {
            Result.Failure(e)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun takeOff(tick: Long): Result<GalaxyState> {
        return try {
            val state = requireState()

            if (state.currentPlanetId == null) {
                throw OnCraftError.WrongLocation("Not on any planet")
            }

            val planetId = state.currentPlanetId ?: ""
            val newState = GalaxyState.Active(
                galaxyId = state.galaxyId,
                currentSystemId = state.currentSystemId,
                currentPlanetId = null,
                currentFacilityId = null,
                fuel = state.fuel,
                visitedSystemIds = state.visitedSystemIds
            )
            currentState = newState

            eventBus?.publish(PlanetTookOffEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                planetId = planetId
            ))

            Result.Success(newState)
        } catch (e: OnCraftError.GalaxyError) {
            Result.Failure(e)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun enterFacility(facilityId: String, tick: Long): Result<Facility> {
        return try {
            val state = requireState()

            if (state.currentPlanetId == null) {
                throw OnCraftError.WrongLocation("Not on any planet")
            }

            if (state.currentFacilityId != null) {
                throw OnCraftError.WrongLocation("Already inside facility ${state.currentFacilityId}")
            }

            val body = currentCelestialBody().getOrThrow()
                ?: throw OnCraftError.PlanetNotFound("Current celestial body not found")

            val facility = body.facilities.find { it.id == facilityId }
                ?: throw OnCraftError.FacilityNotFound("Facility $facilityId not found on ${body.id}")

            val newState = GalaxyState.Active(
                galaxyId = state.galaxyId,
                currentSystemId = state.currentSystemId,
                currentPlanetId = state.currentPlanetId,
                currentFacilityId = facilityId,
                fuel = state.fuel,
                visitedSystemIds = state.visitedSystemIds
            )
            currentState = newState

            eventBus?.publish(FacilityEnteredEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                planetId = state.currentPlanetId ?: "",
                facilityId = facilityId,
                facilityType = facility.type.name
            ))

            Result.Success(facility)
        } catch (e: OnCraftError.GalaxyError) {
            Result.Failure(e)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun exitFacility(tick: Long): Result<GalaxyState> {
        return try {
            val state = requireState()

            if (state.currentFacilityId == null) {
                throw OnCraftError.WrongLocation("Not inside any facility")
            }

            val facilityId = state.currentFacilityId ?: ""
            val newState = GalaxyState.Active(
                galaxyId = state.galaxyId,
                currentSystemId = state.currentSystemId,
                currentPlanetId = state.currentPlanetId,
                currentFacilityId = null,
                fuel = state.fuel,
                visitedSystemIds = state.visitedSystemIds
            )
            currentState = newState

            eventBus?.publish(FacilityLeftEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                facilityId = facilityId
            ))

            Result.Success(newState)
        } catch (e: OnCraftError.GalaxyError) {
            Result.Failure(e)
        } catch (e: Exception) {
            Result.Failure(e)
        }
    }

    override suspend fun restore(galaxy: Galaxy, state: GalaxyState): Result<GalaxyState> {
        currentGalaxy = galaxy
        currentState = state
        return Result.Success(state)
    }
}
