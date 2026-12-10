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
 * the server's daemon threads; [publish] and [latestInput] are called only from the demo caller
 * loop, so snapshot mapping and simulation never run on a socket thread.
 *
 * Client render commands other than `SET_VEHICLE_INPUT` are acknowledged as rejected. Vehicle
 * input is validated by [NetRenderInput] and coalesced into at most one network input frame per
 * host tick; the demo loop owns the pacing and forwards that frame through [NetworkClient].
 */
class NetRenderBridge(
    port: Int,
) : AutoCloseable {
    private val input = NetRenderInput()
    private val server = RenderTcpServer(
        port = port,
        onCommand = input::handle,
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

    /**
     * Latest vehicle intent received from the native render client, or `null` while no input has
     * arrived. The caller should send these commands at most once per host tick.
     */
    fun latestInput(): NetVehicleInput? = input.latest()

    override fun close() {
        server.close()
    }

    companion object {
        const val READ_ONLY_CODE: String = "READ_ONLY_NET_DEMO"

        fun rejectCommand(command: RenderCommand): CommandAck = CommandAck(
            commandId = command.commandId,
            accepted = false,
            code = READ_ONLY_CODE,
            message = "The network render demo only accepts SET_VEHICLE_INPUT commands",
        )
    }
}
