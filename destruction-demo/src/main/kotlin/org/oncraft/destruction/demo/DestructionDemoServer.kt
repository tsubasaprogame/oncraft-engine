package org.oncraft.destruction.demo

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.bridge.RenderProtocolMode
import org.oncraft.render.bridge.RenderTcpServer

/**
 * Loopback transport for the destruction demo.
 *
 * JSON Lines is the default because the entity/camera channels are schema-v1 JSON only. The
 * demo is presentation-only: every client command is rejected with `UNSUPPORTED_COMMAND`.
 */
class DestructionDemoServer(
    port: Int,
    private val simulation: DestructionDemoSimulation,
    protocolMode: RenderProtocolMode = RenderProtocolMode.JSON,
    onClientConnected: () -> Unit = {},
) : AutoCloseable {
    private val server = RenderTcpServer(
        port = port,
        onCommand = ::rejectCommand,
        disconnectedAckRetention = 256,
        deltaEnabled = false,
        protocolMode = protocolMode,
        onClientConnected = onClientConnected,
    )

    val localPort: Int
        get() = server.localPort

    fun start() {
        // Publish before binding so a client that connects immediately receives this snapshot
        // from the accept path without a publish/accept race.
        server.publish(simulation.initialSnapshot())
        server.start()
    }

    fun publish(snapshot: RenderSnapshot) {
        server.publish(snapshot)
    }

    override fun close() {
        server.close()
    }

    private fun rejectCommand(command: RenderCommand): CommandAck = CommandAck(
        schemaVersion = RENDER_SCHEMA_VERSION,
        commandId = command.commandId,
        accepted = false,
        code = "UNSUPPORTED_COMMAND",
        message = "destruction-demo is presentation-only",
    )
}
