package org.oncraft.render.bridge

import org.oncraft.render.api.RenderSnapshot
import org.oncraft.session.api.FlightSession

class BridgeRuntime(
    private val session: FlightSession,
    private val mapper: SnapshotMapper,
    private val gate: CommandGate,
    private val server: RenderTcpServer,
    private val snapshotTransform: (RenderSnapshot) -> RenderSnapshot = { it },
) {
    fun publishSnapshot() {
        server.publish(snapshotTransform(mapper.map(session)))
    }

    fun drainCommands() {
        val acknowledgements = gate.drain(session)
        acknowledgements.forEach(server::sendAck)
        if (acknowledgements.any { it.accepted }) publishSnapshot()
    }
}
