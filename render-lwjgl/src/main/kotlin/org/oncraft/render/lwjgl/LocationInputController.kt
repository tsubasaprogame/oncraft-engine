package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase

class LocationInputController(private val commandIds: () -> String) {
    fun requestLanding(snapshot: RenderSnapshot): RenderCommand? {
        val location = snapshot.location
        if (location.kind != RenderLocationKind.SPACE ||
            snapshot.worldPhase != RenderWorldPhase.PLANNING
        ) {
            return null
        }
        val pending = location.pendingLanding
        if (pending != null) {
            return if (pending.targetId in location.landableTargetIds) {
                command(RenderCommandKind.COMPLETE_LANDING, pending.targetId)
            } else {
                null
            }
        }
        val targetId = LandingTargetSelector.nearestPlanetOrMoon(snapshot) ?: return null
        return command(RenderCommandKind.REQUEST_LANDING, targetId)
    }

    fun takeoff(snapshot: RenderSnapshot): RenderCommand? {
        if (snapshot.location.kind == RenderLocationKind.SPACE) return null
        return command(RenderCommandKind.TAKEOFF)
    }

    fun enterFacility(snapshot: RenderSnapshot, key: Int): RenderCommand? {
        if (snapshot.location.kind != RenderLocationKind.PLANET || key !in 1..9) return null
        val facility = snapshot.location.facilities.getOrNull(key - 1) ?: return null
        return command(RenderCommandKind.ENTER_FACILITY, facility.id)
    }

    fun leaveFacility(snapshot: RenderSnapshot): RenderCommand? {
        if (snapshot.location.kind != RenderLocationKind.FACILITY) return null
        return command(RenderCommandKind.LEAVE_FACILITY)
    }

    private fun command(kind: RenderCommandKind, targetId: String? = null) = RenderCommand(
        commandId = commandIds(),
        kind = kind,
        targetId = targetId,
    )
}
