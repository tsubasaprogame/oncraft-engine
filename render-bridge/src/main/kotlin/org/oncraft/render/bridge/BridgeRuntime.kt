package org.oncraft.render.bridge

import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.session.api.FlightSession

class BridgeRuntime(
    private val session: FlightSession,
    private val mapper: SnapshotMapper,
    private val gate: CommandGate,
    private val server: RenderTcpServer,
    private val locationProvider: LocationSnapshotProvider? = null,
    private val interactionProvider: InteractionSnapshotProvider? = null,
    private val snapshotTransform: (RenderSnapshot) -> RenderSnapshot = { it },
    private val locationTransitions: LocationTransitionService? = null,
) {
    private var locationRefreshRetry = false
    private var interactionRefreshRetry = false

    suspend fun initialize() {
        if (locationProvider != null) {
            val error = locationProvider.refresh(session)
            if (error != null) {
                locationRefreshRetry = true
                server.sendError(error)
                return
            }
            locationRefreshRetry = false
        }
        if (interactionProvider != null) {
            val error = interactionProvider.refresh(gate.activeDialogueSessionId())
            if (error != null) {
                interactionRefreshRetry = true
                server.sendError(error)
                return
            }
            interactionRefreshRetry = false
        }
        publishSnapshot()
    }

    fun publishSnapshot() {
        if (locationRefreshRetry || interactionRefreshRetry) return
        val pending = session.landingIntent?.let { RenderLanding(it.targetId, it.startedAtTick) }
        server.publish(
            snapshotTransform(
                mapper.map(
                    session = session,
                    location = locationProvider?.current() ?: RenderLocation(),
                    pendingLanding = pending,
                    interaction = interactionProvider?.current(),
                ),
            ),
        )
    }

    suspend fun completePendingLanding() {
        val transitions = locationTransitions ?: return
        val pending = session.pendingPlayerDocking ?: return
        transitions.completeLanding(pending.targetId)
        if (locationProvider != null) {
            val error = locationProvider.refresh(session)
            if (error != null) {
                locationRefreshRetry = true
                server.sendError(error)
                return
            }
            locationRefreshRetry = false
        }
        publishSnapshot()
    }

    suspend fun drainCommands() {
        val interactionBefore = interactionProvider?.current()
        val interactionRetried = interactionRefreshRetry
        val landingBefore = session.landingIntent to session.pendingPlayerDocking
        val acknowledgements = gate.drain(session)
        acknowledgements.forEach(server::sendAck)
        val landingAfter = session.landingIntent to session.pendingPlayerDocking
        val pendingChanged = landingBefore != landingAfter
        val acceptedLocation = acknowledgements.any {
            it.accepted && gate.isLocationCommand(it.commandId)
        }
        val interactionTouched = acknowledgements.any { gate.isInteractionCommand(it.commandId) }
        var locationRefreshed = false
        if (locationProvider != null && (acceptedLocation || locationRefreshRetry)) {
            val error = locationProvider.refresh(session)
            if (error != null) {
                locationRefreshRetry = true
                if (interactionProvider != null && (acceptedLocation || interactionTouched)) {
                    interactionRefreshRetry = true
                }
                server.sendError(error)
                return
            }
            locationRefreshRetry = false
            locationRefreshed = true
        }
        if (interactionProvider != null &&
            (acceptedLocation || interactionTouched || interactionRefreshRetry)
        ) {
            val error = interactionProvider.refresh(gate.activeDialogueSessionId())
            if (error != null) {
                interactionRefreshRetry = true
                server.sendError(error)
                return
            }
            interactionRefreshRetry = false
            gate.synchronizeDialogue(interactionProvider.current().dialogue?.sessionId)
        }
        val interactionChanged = interactionProvider != null && interactionBefore != interactionProvider.current()
        if (acknowledgements.any { it.accepted } || pendingChanged || locationRefreshed ||
            interactionChanged || interactionRetried
        ) {
            publishSnapshot()
        }
    }
}
