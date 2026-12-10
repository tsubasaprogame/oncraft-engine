package org.oncraft.fps.demo

import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.bridge.RenderProtocolMode
import org.oncraft.render.bridge.RenderTcpServer

/**
 * Loopback transport for the FPS demo.
 *
 * JSON Lines is required: the entity and camera channels are schema-v1 JSON
 * only; binary v2 intentionally does not carry them yet.
 */
class FpsDemoServer(
    port: Int,
    private val simulation: FpsDemoSimulation,
    protocolMode: RenderProtocolMode = RenderProtocolMode.JSON,
) : AutoCloseable {
    private val server = RenderTcpServer(
        port = port,
        onCommand = simulation::handleCommand,
        disconnectedAckRetention = 256,
        deltaEnabled = false,
        protocolMode = protocolMode,
    )

    val localPort: Int get() = server.localPort

    fun start() {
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
