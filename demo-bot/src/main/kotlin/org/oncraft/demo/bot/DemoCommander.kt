package org.oncraft.demo.bot

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import java.util.Locale

class DemoCommander(
    private val transport: DemoTransport,
    private val journal: DemoJournal,
) {
    private var nextCommandNumber = 1L

    @Synchronized
    fun call(
        stage: DemoStage,
        kind: RenderCommandKind,
        x: Int? = null,
        y: Int? = null,
        slotIndex: Int? = null,
        targetId: String? = null,
        sessionId: String? = null,
        choiceId: String? = null,
        quantity: Int? = null,
    ): CommandAck {
        val command = RenderCommand(
            commandId = String.format(Locale.ROOT, "bot-%06d", nextCommandNumber++),
            kind = kind,
            x = x,
            y = y,
            slotIndex = slotIndex,
            targetId = targetId,
            sessionId = sessionId,
            choiceId = choiceId,
            quantity = quantity,
        )
        journal.command(stage, command)
        val ack = try {
            transport.send(command)
        } catch (error: DemoTransportException) {
            journal.error(
                stage,
                "Command ${command.commandId} failed: ${error.message}",
                fields = mapOf("commandId" to command.commandId, "code" to error.code),
            )
            throw DemoException(stage, "[$stage] ${error.message}", error)
        }
        journal.acknowledgement(stage, ack)
        if (!ack.accepted) {
            val code = ack.code ?: "COMMAND_REJECTED"
            val detail = ack.message?.let { ": $it" }.orEmpty()
            journal.error(
                stage,
                "Command ${command.commandId} rejected: $code$detail",
                fields = mapOf("commandId" to command.commandId, "code" to code),
            )
            throw DemoException(stage, "[$stage] Command ${command.commandId} rejected: $code$detail")
        }
        return ack
    }
}
