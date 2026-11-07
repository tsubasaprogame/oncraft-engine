package org.oncraft.render.bridge

import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.session.api.FlightSession

class BridgeRuntime(
    private var session: FlightSession,
    private val mapper: SnapshotMapper,
    private val gate: CommandGate,
    private val server: RenderTcpServer,
    private val locationProvider: LocationSnapshotProvider? = null,
    private val interactionProvider: InteractionBoundary? = null,
    private val snapshotTransform: (RenderSnapshot) -> RenderSnapshot = { it },
    private val hyperjumpBoundary: HyperjumpBoundary? = null,
) {
    private var locationRefreshRetry = false
    private var interactionRefreshRetry = false
    private var publishedLocationRevision = gate.locationRevision()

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
            val error = interactionProvider.refresh()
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
        val pending = gate.pendingLanding()?.let { RenderLanding(it.targetId, it.requestTick) }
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
        publishedLocationRevision = gate.locationRevision()
    }

    suspend fun drainCommands() {
        val interactionBefore = interactionProvider?.current()
        val interactionRetried = interactionRefreshRetry
        val acknowledgements = gate.drain(session)
        hyperjumpBoundary?.let { session = it.currentSession }
        acknowledgements.forEach(server::sendAck)
        val pendingChanged = publishedLocationRevision != gate.locationRevision()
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
        if (interactionProvider != null) {
            val error = interactionProvider.refresh()
            if (error != null) {
                interactionRefreshRetry = true
                server.sendError(error)
                return
            }
            interactionRefreshRetry = false
        }
        val interactionChanged = interactionProvider != null && interactionBefore != interactionProvider.current()
        if (acknowledgements.any { it.accepted } || pendingChanged || locationRefreshed ||
            interactionChanged || interactionRetried
        ) {
            publishSnapshot()
        }
    }
}
