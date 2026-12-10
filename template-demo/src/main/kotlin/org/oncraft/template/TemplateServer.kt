package org.oncraft.template

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.bridge.RenderProtocolMode
import org.oncraft.render.bridge.RenderTcpServer

/**
 * Loopback render transport for the template.
 *
 * JSON Lines schema v1 is the default because entity and camera channels are JSON-only. The
 * template is presentation-only: every client command is rejected with `TEMPLATE_READ_ONLY`.
 */
class TemplateServer(
    port: Int,
    private val simulation: TemplateSimulation,
    protocolMode: RenderProtocolMode = RenderProtocolMode.JSON,
) : AutoCloseable {
    private val server = RenderTcpServer(
        port = port,
        onCommand = ::rejectCommand,
        disconnectedAckRetention = 256,
        deltaEnabled = false,
        protocolMode = protocolMode,
    )

    val localPort: Int
        get() = server.localPort

    fun start() {
        // Publish before binding so an immediate client receives the initial snapshot from the
        // accept path without a publish/accept race.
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
        code = "TEMPLATE_READ_ONLY",
        message = "template-demo is driven by its deterministic simulation; edit gameplay in :template-demo",
    )
}
