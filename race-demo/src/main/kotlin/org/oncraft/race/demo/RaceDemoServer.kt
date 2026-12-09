package org.oncraft.race.demo

import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.bridge.RenderProtocolMode
import org.oncraft.render.bridge.RenderTcpServer

/**
 * Loopback transport for the race demo. JSON Lines is the default because entity and camera
 * channels are schema-v1 JSON only; binary v2 intentionally does not carry them yet.
 */
class RaceDemoServer(
    port: Int,
    private val simulation: RaceDemoSimulation,
    protocolMode: RenderProtocolMode = RenderProtocolMode.JSON,
) : AutoCloseable {
    private val server = RenderTcpServer(
        port = port,
        onCommand = simulation::handleCommand,
        disconnectedAckRetention = 256,
        deltaEnabled = false,
        protocolMode = protocolMode,
    )

    val localPort: Int
        get() = server.localPort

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
