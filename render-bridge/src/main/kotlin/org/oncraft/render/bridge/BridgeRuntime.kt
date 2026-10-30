package org.oncraft.render.bridge

import org.oncraft.session.api.FlightSession

class BridgeRuntime(
    private val session: FlightSession,
    private val mapper: SnapshotMapper,
    private val gate: CommandGate,
    private val server: RenderTcpServer,
) {
    fun publishSnapshot() {
        server.publish(mapper.map(session))
    }

    fun drainCommands() {
        gate.drain(session).forEach(server::sendAck)
    }
}
