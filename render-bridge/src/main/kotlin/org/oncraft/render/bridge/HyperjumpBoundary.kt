package org.oncraft.render.bridge

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import kotlin.math.hypot

/** Owns the active flight session and atomic player transitions between systems. */
class HyperjumpBoundary(
    initialSession: FlightSession,
    private val galaxy: GalaxyEngineAPI,
    private val sessionLoader: (String) -> FlightSession?,
    private val dematerializeSystem: (String) -> Unit = {},
) {
    var currentSession: FlightSession = initialSession
        private set

    suspend fun jump(targetSystemId: String): Result<FlightSession> {
        val source = currentSession
        if (source.worldPhase != WorldPhase.PLANNING || source.inCombat) {
            return failure("Hyperjump requires PLANNING outside combat")
        }
        val location = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value as? GalaxyState.Active
                ?: return failure("Hyperjump requires an active galaxy")
        }
        if (location.currentSystemId != source.map.id ||
            location.currentPlanetId != null || location.currentFacilityId != null
        ) {
            return failure("Hyperjump requires open space in ${source.map.id}")
        }
        val jumpPoint = source.map.jumpPoints.firstOrNull { it.targetSystemId == targetSystemId }
            ?: return failure("No jump point leads from ${source.map.id} to $targetSystemId")
        val player = source.playerShip() ?: return failure("Player ship not found")
        val distance = hypot(
            (player.coordinates.x - jumpPoint.coordinates.x).toDouble(),
            (player.coordinates.y - jumpPoint.coordinates.y).toDouble(),
        )
        if (distance > jumpPoint.radius) {
            return failure("Player is outside jump point ${jumpPoint.id}")
        }
        val route = when (val routes = galaxy.availableRoutes()) {
            is Result.Failure -> return routes
            is Result.Success -> routes.value.firstOrNull { it.toSystemId == targetSystemId }
                ?: return failure("No route leads from ${source.map.id} to $targetSystemId")
        }
        if (location.fuel < route.fuelCost) {
            return Result.Failure(
                OnCraftError.NotEnoughFuel("Need ${route.fuelCost} fuel, have ${location.fuel}"),
            )
        }
        val target = sessionLoader(targetSystemId)
            ?: return failure("System not found: $targetSystemId")
        val targetPlayer = target.playerShip() ?: return failure("Player ship not found in $targetSystemId")
        val arrival = target.map.jumpPoints.firstOrNull { it.targetSystemId == source.map.id }?.coordinates
            ?: Coordinates(target.map.width / 2, target.map.height / 2)

        dematerializeSystem(source.map.id)
        return when (val travelled = galaxy.travel(route.id, source.gameTime.tick)) {
            is Result.Failure -> travelled
            is Result.Success -> {
                target.replaceState(
                    target.state.withShip(
                        targetPlayer.copy(
                            coordinates = arrival,
                            velocity = Velocity.ZERO,
                            targetCoordinates = null,
                            targetShipId = null,
                            targetObjectId = null,
                            fractionalAccum = Velocity.ZERO,
                            targetFloatX = null,
                            targetFloatY = null,
                        ),
                    ),
                )
                target.advanceTime(GameTime.SECONDS_PER_HOUR.toDouble())
                currentSession = target
                Result.Success(target)
            }
        }
    }

    private fun failure(message: String): Result.Failure =
        Result.Failure(OnCraftError.WrongLocation(message))
}
