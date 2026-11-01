package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderLandingTiming
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot

data class LocationFacilityPip(
    val key: Int,
    val facilityId: String,
    val name: String,
    val kind: String,
)

class LocationPresentation(snapshot: RenderSnapshot) {
    private val location = snapshot.location

    val landingProgress: Int? = location.pendingLanding?.let { pending ->
        RenderLandingTiming.progressTicks(snapshot.tick, pending.requestTick)
    }
    val facilityPips: List<LocationFacilityPip> = location.facilities.mapIndexedNotNull { index, facility ->
        val key = index + 1
        when (location.kind) {
            RenderLocationKind.SPACE -> null
            RenderLocationKind.PLANET -> LocationFacilityPip(key, facility.id, facility.name, facility.kind)
            RenderLocationKind.FACILITY -> if (facility.id == location.facilityId) {
                LocationFacilityPip(key, facility.id, facility.name, facility.kind)
            } else {
                null
            }
        }
    }
    val title: String = when (location.kind) {
        RenderLocationKind.SPACE -> if (landingProgress == null) {
            "SPACE"
        } else {
            "SPACE — Landing $landingProgress/${RenderLandingTiming.DURATION_TICKS}"
        }
        RenderLocationKind.PLANET -> {
            val facilities = location.facilities.mapIndexed { index, facility ->
                "${index + 1}: ${facility.name}"
            }.joinToString(" | ")
            listOfNotNull(
                "PLANET ${location.planetId.orEmpty()}",
                facilities.ifEmpty { null },
            ).joinToString(" — ")
        }
        RenderLocationKind.FACILITY -> {
            val facility = location.facilities.firstOrNull { it.id == location.facilityId }
            "FACILITY ${facility?.name ?: location.facilityId.orEmpty()} — Esc: leave | T: takeoff"
        }
    }
}
