package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.bridge.RenderProtocolMode
import org.oncraft.render.bridge.RenderTcpServer

/**
 * Loopback transport for the IRON YARD demo.
 *
 * JSON Lines is required: the `ironYardHud` channel and the additive input
 * command are schema-v1 JSON only; binary v2 intentionally does not carry
 * them yet.
 */
class IronYardDemoServer(
    port: Int,
    private val simulation: IronYardDemoSimulation,
    protocolMode: RenderProtocolMode = RenderProtocolMode.JSON,
    onClientConnected: () -> Unit = {},
) : AutoCloseable {
    private val server = RenderTcpServer(
        port = port,
        onCommand = simulation::handleCommand,
        disconnectedAckRetention = 256,
        deltaEnabled = false,
        protocolMode = protocolMode,
        onClientConnected = {
            simulation.requestFullGeometrySync()
            onClientConnected()
        },
        mergePendingSnapshots = ::mergeIronYardSnapshots,
    )

    val localPort: Int get() = server.localPort

    fun start() {
        // Publish before binding: a client that connects immediately then always
        // receives this snapshot from the accept path, without a publish/accept race.
        server.publish(simulation.initialSnapshot())
        server.start()
    }

    fun publish(snapshot: RenderSnapshot) {
        server.publish(snapshot)
    }

    override fun close() {
        server.close()
    }
}
