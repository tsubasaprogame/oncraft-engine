package org.oncraft.render.bridge

import kotlinx.coroutines.CancellationException
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.session.api.FlightSession

class LocationSnapshotProvider(
    private val galaxy: GalaxyEngineAPI,
) {
    private var cached = RenderLocation()

    suspend fun refresh(session: FlightSession): RenderProtocolError? = try {
        val state = galaxy.current().getOrThrow()
        val body = galaxy.currentCelestialBody().getOrThrow()
        cached = if (body == null) {
            RenderLocation(
                kind = RenderLocationKind.SPACE,
                systemId = session.map.id,
            )
        } else {
            RenderLocation(
                kind = if (state.currentFacilityId == null) {
                    RenderLocationKind.PLANET
                } else {
                    RenderLocationKind.FACILITY
                },
                systemId = session.map.id,
                planetId = body.id,
                facilityId = state.currentFacilityId,
                facilities = body.facilities.map { facility ->
                    RenderFacility(
                        id = facility.id,
                        name = facility.name,
                        kind = facility.type.name,
                        hubDialogueId = facility.hubDialogueId,
                        hubNpcId = facility.hubNpcId,
                    )
                },
            )
        }
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        RenderProtocolError(
            code = "LOCATION_REFRESH_FAILED",
            message = error.message ?: "Failed to refresh location",
        )
    }

    fun current(): RenderLocation = cached
}
