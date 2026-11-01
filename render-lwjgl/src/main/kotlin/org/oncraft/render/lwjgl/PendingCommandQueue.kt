package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import java.util.ArrayDeque

internal class PendingCommandQueue(
    private val retention: Int = 1024,
) {
    private val commands = ArrayDeque<RenderCommand>()

    init {
        require(retention > 0) { "retention must be positive" }
    }

    fun add(command: RenderCommand) {
        commands.addLast(command)
        while (commands.size > retention) commands.removeFirst()
    }

    fun drainAcknowledged(ackFor: (String) -> CommandAck?): List<Pair<RenderCommand, CommandAck>> {
        val drained = mutableListOf<Pair<RenderCommand, CommandAck>>()
        val iterator = commands.iterator()
        while (iterator.hasNext()) {
            val command = iterator.next()
            val ack = ackFor(command.commandId) ?: continue
            iterator.remove()
            drained += command to ack
        }
        return drained
    }
}
