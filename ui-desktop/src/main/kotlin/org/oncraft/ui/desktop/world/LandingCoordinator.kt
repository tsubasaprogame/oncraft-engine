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
        val pending = navigation.pendingLandId ?: return
        if (!session.canLand(pending)) return

        if (!navigation.landingActive) {
            navigation.landingActive = true
            navigation.landingProgress = 0f
        }
        navigation.landingProgress = (navigation.landingProgress + 0.033f).coerceAtMost(1f)
        if (navigation.landingProgress >= 1f) {
            completion = session to pending
        }
        stopBatch = true
    }

    fun consumeCompletion(): Pair<FlightSession, String>? {
        val result = completion
        completion = null
        return result
    }
}
