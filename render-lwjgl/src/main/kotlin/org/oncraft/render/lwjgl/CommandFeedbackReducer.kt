package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError

class CommandFeedbackReducer {
    private var rejectionTitle: String? = null
    private var protocolTitle: String? = null
    private var lastProtocolError: RenderProtocolError? = null

    fun beginCommandBatch(): String {
        rejectionTitle = null
        protocolTitle = null
        return DEFAULT_TITLE
    }

    fun reduce(
        acknowledgements: List<Pair<RenderCommand, CommandAck>>,
        protocolError: RenderProtocolError?,
    ): String? {
        if (protocolError !== lastProtocolError) {
            lastProtocolError = protocolError
            protocolTitle = protocolError?.let { "OnCraft — ERROR ${it.code}: ${it.message}" }
        }
        protocolTitle?.let { return it }
        rejectionTitle?.let { return it }
        val rejected = acknowledgements.firstOrNull { !it.second.accepted }
        if (rejected != null) {
            return commandTitle(rejected).also { rejectionTitle = it }
        }
        return acknowledgements.lastOrNull()?.let(::commandTitle)
    }

    private fun commandTitle(acknowledgement: Pair<RenderCommand, CommandAck>): String {
        val (command, ack) = acknowledgement
        val status = if (ack.accepted) "ACK" else "REJECTED"
        val slot = command.slotIndex?.let { " slot $it" }.orEmpty()
        val detail = listOfNotNull(ack.code, ack.message)
            .joinToString(separator = ": ")
            .let { if (it.isEmpty()) "" else " — $it" }
        return "OnCraft — $status ${command.kind}$slot$detail"
    }

    private companion object {
        const val DEFAULT_TITLE = "OnCraft — external renderer"
    }
}
