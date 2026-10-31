package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase

class LocationInputController(private val commandIds: () -> String) {
    private var observedPending: RenderLanding? = null
    private var completedPending: RenderLanding? = null

    fun requestLanding(snapshot: RenderSnapshot): RenderCommand? {
        observe(snapshot)
        val location = snapshot.location
        if (location.kind != RenderLocationKind.SPACE ||
            snapshot.worldPhase != RenderWorldPhase.PLANNING ||
            location.pendingLanding != null
        ) {
            return null
        }
        val targetId = LandingTargetSelector.nearestPlanetOrMoon(snapshot) ?: return null
        return command(RenderCommandKind.REQUEST_LANDING, targetId)
    }

    fun completeLanding(snapshot: RenderSnapshot): RenderCommand? {
        observe(snapshot)
        val location = snapshot.location
        val pending = location.pendingLanding ?: return null
        if (location.kind != RenderLocationKind.SPACE ||
            snapshot.worldPhase != RenderWorldPhase.PLANNING ||
            snapshot.tick - pending.requestTick < LANDING_TICKS ||
            pending.targetId !in location.landableTargetIds ||
            pending == completedPending
        ) {
            return null
        }
        completedPending = pending
        return command(RenderCommandKind.COMPLETE_LANDING, pending.targetId)
    }

    fun takeoff(snapshot: RenderSnapshot): RenderCommand? {
        observe(snapshot)
        if (snapshot.location.kind == RenderLocationKind.SPACE) return null
        return command(RenderCommandKind.TAKEOFF)
    }

    fun enterFacility(snapshot: RenderSnapshot, key: Int): RenderCommand? {
        observe(snapshot)
        if (snapshot.location.kind != RenderLocationKind.PLANET || key !in 1..9) return null
        val facility = snapshot.location.facilities.getOrNull(key - 1) ?: return null
        return command(RenderCommandKind.ENTER_FACILITY, facility.id)
    }

    fun leaveFacility(snapshot: RenderSnapshot): RenderCommand? {
        observe(snapshot)
        if (snapshot.location.kind != RenderLocationKind.FACILITY) return null
        return command(RenderCommandKind.LEAVE_FACILITY)
    }

    private fun observe(snapshot: RenderSnapshot) {
        val pending = snapshot.location.pendingLanding
        if (pending != observedPending) {
            observedPending = pending
            completedPending = null
        }
    }

    private fun command(kind: RenderCommandKind, targetId: String? = null) = RenderCommand(
        commandId = commandIds(),
        kind = kind,
        targetId = targetId,
    )

    private companion object {
        const val LANDING_TICKS = 90L
    }
}
