package org.oncraft.render.bridge

import org.oncraft.session.api.FlightSession

/** Opt-in manual-render convenience; normal starts and saved games are unaffected. */
internal fun startNearLandingTarget(session: FlightSession, targetId: String?) {
    if (targetId != null) {
        session.teleportPlayerTo(targetId).getOrThrow()
    }
}
