package org.oncraft.ui.desktop.world

import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase

internal class LandingCoordinator(
    private val navigation: NavigationState,
) {
    var stopBatch: Boolean = false
        private set

    private var completion: Pair<FlightSession, String>? = null
    private var elapsedTicks = 0

    fun beginBatch() {
        stopBatch = false
    }

    fun onTick(session: FlightSession) {
        val pending = navigation.pendingLandId
        if (pending == null) {
            elapsedTicks = 0
            return
        }

        elapsedTicks++
        if (!navigation.landingActive) {
            navigation.landingActive = true
            navigation.landingProgress = 0f
        }
        navigation.landingProgress = (elapsedTicks / FULL_TURN_TICKS.toFloat()).coerceAtMost(1f)
        if (elapsedTicks < FULL_TURN_TICKS ||
            session.worldPhase != WorldPhase.PLANNING ||
            !session.canLand(pending)
        ) {
            return
        }

        completion = session to pending
        stopBatch = true
    }

    private companion object {
        const val FULL_TURN_TICKS = 90
    }

    fun consumeCompletion(): Pair<FlightSession, String>? {
        val result = completion
        completion = null
        return result
    }
}
