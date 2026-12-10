package org.oncraft.net.render

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.bridge.RenderProtocolMode
import org.oncraft.render.bridge.RenderTcpServer

/**
 * Thin owner of the existing [RenderTcpServer].
 *
 * The server runs the JSON Lines schema-v1 transport in single-client mode. Socket I/O lives on
 * the server's daemon threads; [publish] is called only from the demo caller loop, so snapshot
 * mapping and simulation never run on a socket thread.
 *
 * The network demo is read-only: client render commands are acknowledged as rejected instead of
 * being forwarded into the host-authoritative simulation.
 */
class NetRenderBridge(
    port: Int,
    private val onCommand: (RenderCommand) -> CommandAck = ::rejectCommand,
) : AutoCloseable {
    private val server = RenderTcpServer(
        port = port,
        onCommand = onCommand,
        disconnectedAckRetention = 64,
        deltaEnabled = false,
        protocolMode = RenderProtocolMode.JSON,
    )

    /** Actual bound loopback port; useful when [port] was `0`. */
    val localPort: Int
        get() = server.localPort

    fun start() {
        server.start()
    }

    fun publish(snapshot: RenderSnapshot) {
        server.publish(snapshot)
    }

    override fun close() {
        server.close()
    }

    companion object {
        const val READ_ONLY_CODE: String = "READ_ONLY_NET_DEMO"

        fun rejectCommand(command: RenderCommand): CommandAck = CommandAck(
            commandId = command.commandId,
            accepted = false,
            code = READ_ONLY_CODE,
            message = "The network render demo only visualises host snapshots",
        )
    }
}
