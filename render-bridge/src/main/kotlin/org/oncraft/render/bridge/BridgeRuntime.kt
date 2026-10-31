package org.oncraft.render.bridge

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
    private val snapshotTransform: (RenderSnapshot) -> RenderSnapshot = { it },
) {
    private var refreshRetry = false

    suspend fun initialize() {
        val provider = locationProvider
        if (provider == null) {
            publishSnapshot()
            return
        }
        val error = provider.refresh(session)
        if (error != null) {
            refreshRetry = true
            server.sendError(error)
            return
        }
        refreshRetry = false
        publishSnapshot()
    }

    fun publishSnapshot() {
        if (refreshRetry) return
        val pending = gate.pendingLanding()?.let { RenderLanding(it.targetId, it.requestTick) }
        server.publish(
            snapshotTransform(
                mapper.map(
                    session,
                    locationProvider?.current() ?: RenderLocation(),
                    pending,
                ),
            ),
        )
    }

    suspend fun drainCommands() {
        val landingInvalidated = gate.consumeLandingInvalidation()
        val pendingBefore = gate.pendingLanding()
        val acknowledgements = gate.drain(session)
        acknowledgements.forEach(server::sendAck)
        val pendingChanged = landingInvalidated || pendingBefore != gate.pendingLanding()
        val acceptedLocation = locationProvider != null && acknowledgements.any {
            it.accepted && gate.isLocationCommand(it.commandId)
        }
        var refreshed = false
        if (locationProvider != null && (acceptedLocation || refreshRetry)) {
            val error = locationProvider.refresh(session)
            if (error != null) {
                refreshRetry = true
                server.sendError(error)
                return
            }
            refreshRetry = false
            refreshed = true
        }
        if (acknowledgements.any { it.accepted } || pendingChanged || refreshed) publishSnapshot()
    }
}
