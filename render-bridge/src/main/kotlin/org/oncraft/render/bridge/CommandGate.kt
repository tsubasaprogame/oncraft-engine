package org.oncraft.render.bridge

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.session.api.FlightSession

/** Network threads submit; only the game thread drains at a tick boundary. */
class CommandGate {
    private val lock = Any()
    private val pending = LinkedHashMap<String, RenderCommand>()
    private val inFlight = mutableSetOf<String>()
    private val completed = LinkedHashMap<String, CommandAck>()

    fun submit(command: RenderCommand): CommandAck? {
        synchronized(lock) {
            completed[command.commandId]?.let { return it }
            if (pending.containsKey(command.commandId) || inFlight.contains(command.commandId)) {
                return CommandAck(
                    commandId = command.commandId,
                    accepted = true,
                    code = "ALREADY_PENDING",
                )
            }
            val validation = validate(command)
            if (validation != null) {
                completed[command.commandId] = validation
                return validation
            }
            pending[command.commandId] = command
            return null
        }
    }

    fun drain(session: FlightSession): List<CommandAck> {
        val batch = synchronized(lock) {
            val values = pending.values.toList()
            inFlight += values.map { it.commandId }
            pending.clear()
            values
        }
        return batch.map { command ->
            val result = when (command.kind) {
                RenderCommandKind.START_TURN -> session.startTurn()
                RenderCommandKind.SET_AUTOPILOT ->
                    session.setAutopilotTarget(Coordinates(command.x!!, command.y!!))
            }
            val ack = when (result) {
                is Result.Success -> CommandAck(commandId = command.commandId, accepted = true)
                is Result.Failure -> CommandAck(
                    commandId = command.commandId,
                    accepted = false,
                    code = "DOMAIN_REJECTED",
                    message = result.error.message ?: "Command rejected",
                )
            }
            synchronized(lock) {
                completed[command.commandId] = ack
                inFlight -= command.commandId
            }
            ack
        }
    }

    private fun validate(command: RenderCommand): CommandAck? {
        val code = when {
            command.commandId.isBlank() -> "INVALID_COMMAND_ID"
            command.schemaVersion != RENDER_SCHEMA_VERSION -> "INCOMPATIBLE_SCHEMA"
            command.kind == RenderCommandKind.SET_AUTOPILOT &&
                (command.x == null || command.y == null) -> "INVALID_COORDINATES"
            else -> null
        } ?: return null
        return CommandAck(
            commandId = command.commandId,
            accepted = false,
            code = code,
            message = code,
        )
    }
}
