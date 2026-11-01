package org.oncraft.ui.desktop.world

import org.oncraft.session.api.FlightSession

internal class LandingCoordinator(
    private val navigation: NavigationState,
) {
    var stopBatch: Boolean = false
        private set
    private var completion: Pair<FlightSession, String>? = null

    fun beginBatch() {
        stopBatch = false
    }

    fun onTick(session: FlightSession) {
        val pending = session.pendingPlayerDocking ?: return
        completion = session to pending.targetId
        stopBatch = true
    }

    fun consumeCompletion(): Pair<FlightSession, String>? {
        val result = completion
        completion = null
        return result
    }
}
