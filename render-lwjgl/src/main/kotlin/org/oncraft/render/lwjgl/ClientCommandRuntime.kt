package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.client.RenderClient

internal interface ClientCommandTransport {
    fun send(command: RenderCommand)

    fun ackFor(commandId: String): CommandAck?

    fun protocolError(): RenderProtocolError?
}

internal class RenderClientCommandTransport(
    private val client: RenderClient,
) : ClientCommandTransport {
    override fun send(command: RenderCommand) = client.send(command)

    override fun ackFor(commandId: String): CommandAck? = client.ackFor(commandId)

    override fun protocolError(): RenderProtocolError? = client.protocolError()
}

internal class ClientCommandRuntime(
    private val transport: ClientCommandTransport,
    private val acknowledgeInteraction: (CommandAck) -> Unit,
    pendingRetention: Int = 1024,
) {
    private val pendingCommands = PendingCommandQueue(pendingRetention)
    private val feedback = CommandFeedbackReducer()
    private val localFailures = mutableListOf<Pair<RenderCommand, CommandAck>>()

    fun submit(commands: List<RenderCommand>): String? {
        if (commands.isEmpty()) return null
        val title = feedback.beginCommandBatch()
        commands.forEach { command ->
            pendingCommands.add(command)?.let { evicted ->
                localFailures += evicted to CommandAck(
                    commandId = evicted.commandId,
                    accepted = false,
                    code = "COMMAND_QUEUE_OVERFLOW",
                    message = "Pending command evicted",
                )
            }
            transport.send(command)
        }
        return title
    }

    fun advance(snapshot: RenderSnapshot?): String? {
        val terminalAcks = pendingCommands.drainAcknowledged(transport::ackFor)
        terminalAcks.forEach { (_, ack) -> acknowledgeInteraction(ack) }
        val evictions = localFailures.toList()
        localFailures.clear()
        return feedback.reduce(terminalAcks + evictions, transport.protocolError())
            ?: snapshot?.let { LocationPresentation(it).title }
    }
}
