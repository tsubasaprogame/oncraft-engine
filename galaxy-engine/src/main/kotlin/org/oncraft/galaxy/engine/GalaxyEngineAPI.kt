package org.oncraft.galaxy.engine

import org.oncraft.core.errors.Result
import org.oncraft.galaxy.model.Facility
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.galaxy.model.Route
import org.oncraft.galaxy.model.StarSystem
import org.oncraft.space.model.CelestialBody

interface GalaxyEngineAPI {
    suspend fun start(galaxy: Galaxy): Result<GalaxyState>
    suspend fun current(): Result<GalaxyState>
    fun matchesLocation(locationId: String): Boolean = false
    suspend fun galaxy(): Result<Galaxy>
    suspend fun currentSystem(): Result<StarSystem>
    suspend fun currentCelestialBody(): Result<CelestialBody?>
    suspend fun availableRoutes(): Result<List<Route>>
    suspend fun travel(routeId: String, tick: Long = 0L): Result<GalaxyState>
    suspend fun land(planetId: String, tick: Long = 0L): Result<GalaxyState>
    suspend fun takeOff(tick: Long = 0L): Result<GalaxyState>
    suspend fun enterFacility(facilityId: String, tick: Long = 0L): Result<Facility>
    suspend fun exitFacility(tick: Long = 0L): Result<GalaxyState>
    suspend fun restore(galaxy: Galaxy, state: GalaxyState): Result<GalaxyState>
    suspend fun refuel(): Result<GalaxyState> =
        Result.Failure(org.oncraft.core.errors.OnCraftError.GalaxyError("Refuel is not supported"))
}
