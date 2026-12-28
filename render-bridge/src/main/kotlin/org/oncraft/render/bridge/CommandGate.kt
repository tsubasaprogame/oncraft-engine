package org.oncraft.render.bridge

import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.SlotType
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase

/** Network threads submit; only the game thread drains at a tick boundary. */
class CommandGate(
    private val locationTransitions: LocationTransitionService? = null,
    private val interactionBoundary: InteractionBoundary? = null,
    private val completedRetention: Int = 1024,
    private val pendingRetention: Int = 1024,
    private val hyperjumpBoundary: HyperjumpBoundary? = null,
    private val uiActionBoundary: UiActionBoundary? = null,
) {
    private val lock = Any()
    private val pending = LinkedHashMap<String, RenderCommand>()
    private val inFlight = mutableSetOf<String>()
    private val completed = LinkedHashMap<String, CommandAck>()
    private val locationCommandIds = mutableSetOf<String>()
    private val interactionCommandIds = mutableSetOf<String>()

    init {
        require(completedRetention > 0) { "completedRetention must be positive" }
        require(pendingRetention > 0) { "pendingRetention must be positive" }
    }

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
                completeLocked(validation)
                return validation
            }
            if (pending.size >= pendingRetention) {
                val ack = rejection(command.commandId, "COMMAND_QUEUE_FULL")
                completeLocked(ack)
                return ack
            }
            if (command.kind in LOCATION_COMMANDS) locationCommandIds += command.commandId
            if (command.kind in INTERACTION_COMMANDS) interactionCommandIds += command.commandId
            pending[command.commandId] = command
            return null
        }
    }

    internal fun isLocationCommand(commandId: String): Boolean = synchronized(lock) {
        commandId in locationCommandIds
    }

    internal fun isInteractionCommand(commandId: String): Boolean = synchronized(lock) {
        commandId in interactionCommandIds
    }

    suspend fun drain(session: FlightSession): List<CommandAck> {
        val batch = synchronized(lock) {
            val values = pending.values.toList()
            inFlight += values.map { it.commandId }
            pending.clear()
            values
        }
        return batch.map { command ->
            try {
                val ack = when {
                    command.kind == RenderCommandKind.SET_WEAPON_TARGET &&
                        session.playerShip()?.ship?.slotAt(command.slotIndex!!)?.type != SlotType.WEAPON ->
                        rejection(command.commandId, "INVALID_SLOT_INDEX")

                    command.kind == RenderCommandKind.START_COMBAT &&
                        session.worldPhase != WorldPhase.PLANNING ->
                        rejection(command.commandId, "INVALID_WORLD_PHASE")

                    command.kind == RenderCommandKind.HYPERJUMP -> drainHyperjump(command)

                    command.kind in LOCATION_COMMANDS -> drainLocation(command, session)

                    command.kind in INTERACTION_COMMANDS -> drainInteraction(command, session)

                    command.kind == RenderCommandKind.UI_ACTION -> drainUiAction(command, session)

                    else -> {
                        val result: Result<*> = when (command.kind) {
                            RenderCommandKind.START_TURN -> session.startTurn()
                            RenderCommandKind.SET_AUTOPILOT -> {
                                val coordinates = Coordinates(command.x!!, command.y!!)
                                if (session.inCombat) {
                                    session.combatSetWaypoint(coordinates)
                                } else {
                                    session.setAutopilotTarget(coordinates)
                                }
                            }
                            RenderCommandKind.START_COMBAT -> session.startCombat(command.targetId!!)
                            RenderCommandKind.END_COMBAT -> session.endCombat()
                            RenderCommandKind.SET_WEAPON_TARGET ->
                                session.combatSetWeaponTarget(command.slotIndex!!, command.targetId)
                            RenderCommandKind.CLEAR_WEAPON_TARGET ->
                                session.combatSetWeaponTarget(command.slotIndex!!, null)
                            else -> error("Location command dispatched outside location handler")
                        }
                        resultAck(command.commandId, result)
                    }
                }
                synchronized(lock) { completeLocked(ack) }
                ack
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                val ack = CommandAck(
                    commandId = command.commandId,
                    accepted = false,
                    code = "COMMAND_FAILED",
                    message = error.message ?: "Command failed",
                )
                synchronized(lock) { completeLocked(ack) }
                ack
            } finally {
                synchronized(lock) { inFlight -= command.commandId }
            }
        }
    }

    private fun completeLocked(ack: CommandAck) {
        completed[ack.commandId] = ack
        while (completed.size > completedRetention) {
            val eldest = completed.entries.iterator().next()
            completed.remove(eldest.key)
            locationCommandIds -= eldest.key
            interactionCommandIds -= eldest.key
        }
    }

    private suspend fun drainHyperjump(command: RenderCommand): CommandAck {
        val handler = hyperjumpBoundary ?: return rejection(command.commandId, "HYPERJUMP_UNAVAILABLE")
        return resultAck(command.commandId, handler.jump(command.targetId!!))
    }

    private suspend fun drainInteraction(command: RenderCommand, session: FlightSession): CommandAck {
        val handler = interactionBoundary ?: return rejection(command.commandId, "INTERACTION_UNAVAILABLE")
        return resultAck(command.commandId, handler.dispatch(command, session.gameTime.tick))
    }

    private suspend fun drainUiAction(command: RenderCommand, session: FlightSession): CommandAck {
        val handler = uiActionBoundary ?: return rejection(command.commandId, "UNSUPPORTED_COMMAND")
        return resultAck(command.commandId, handler.dispatch(command, session.gameTime.tick))
    }

    private suspend fun drainLocation(command: RenderCommand, session: FlightSession): CommandAck {
        val transitions = locationTransitions
            ?: return rejection(command.commandId, "LOCATION_UNAVAILABLE")
        val ack = when (command.kind) {
            RenderCommandKind.REQUEST_LANDING -> when {
                session.landingIntent != null || session.pendingPlayerDocking != null ->
                    rejection(command.commandId, "LANDING_IN_PROGRESS")
                session.worldPhase != WorldPhase.PLANNING ->
                    rejection(command.commandId, "INVALID_WORLD_PHASE")
                else -> resultAck(command.commandId, transitions.plan(command.targetId!!))
            }

            RenderCommandKind.COMPLETE_LANDING -> when {
                session.worldPhase != WorldPhase.PLANNING ->
                    rejection(command.commandId, "INVALID_WORLD_PHASE")
                else -> resultAck(
                    command.commandId,
                    transitions.completeLanding(command.targetId!!),
                )
            }

            RenderCommandKind.TAKEOFF -> resultAck(command.commandId, transitions.takeoff())
            RenderCommandKind.ENTER_FACILITY ->
                resultAck(command.commandId, transitions.enterFacility(command.targetId!!))
            RenderCommandKind.LEAVE_FACILITY -> resultAck(command.commandId, transitions.leaveFacility())
            else -> error("Not a location command: ${command.kind}")
        }
        if (ack.accepted &&
            (command.kind == RenderCommandKind.LEAVE_FACILITY || command.kind == RenderCommandKind.TAKEOFF)
        ) {
            invalidateDialogue()
        }
        return ack
    }

    private suspend fun invalidateDialogue() {
        interactionBoundary?.invalidateDialogue()
    }

    private fun resultAck(commandId: String, result: Result<*>): CommandAck = when (result) {
        is Result.Success -> CommandAck(commandId = commandId, accepted = true)
        is Result.Failure -> CommandAck(
            commandId = commandId,
            accepted = false,
            code = "DOMAIN_REJECTED",
            message = result.error.message ?: "Command rejected",
        )
    }

    private fun validate(command: RenderCommand): CommandAck? {
        val code = when {
            command.commandId.isBlank() -> "INVALID_COMMAND_ID"
            command.schemaVersion != RENDER_SCHEMA_VERSION -> "INCOMPATIBLE_SCHEMA"
            command.kind == RenderCommandKind.SET_AUTOPILOT &&
                (command.x == null || command.y == null) -> "INVALID_COORDINATES"
            command.kind in TARGET_COMMANDS && command.targetId.isNullOrBlank() -> "INVALID_TARGET_ID"
            command.kind in MARKET_COMMANDS && (command.quantity ?: 0) <= 0 -> "INVALID_QUANTITY"
            command.kind in SESSION_COMMANDS && command.sessionId.isNullOrBlank() -> "INVALID_SESSION_ID"
            command.kind in CHOICE_COMMANDS && command.choiceId.isNullOrBlank() -> "INVALID_CHOICE_ID"
            command.kind == RenderCommandKind.SET_VEHICLE_INPUT -> "UNSUPPORTED_COMMAND"
            command.kind == RenderCommandKind.UI_ACTION && uiActionBoundary == null -> "UNSUPPORTED_COMMAND"
            command.kind == RenderCommandKind.UI_ACTION && command.uiActionId.isNullOrBlank() -> "INVALID_UI_ACTION_ID"
            (command.kind == RenderCommandKind.SET_WEAPON_TARGET ||
                command.kind == RenderCommandKind.CLEAR_WEAPON_TARGET) &&
                (command.slotIndex ?: -1) < 0 -> "INVALID_SLOT_INDEX"
            else -> null
        } ?: return null
        return rejection(command.commandId, code)
    }

    private fun rejection(commandId: String, code: String) = CommandAck(
        commandId = commandId,
        accepted = false,
        code = code,
        message = code,
    )

    private companion object {
        val LOCATION_COMMANDS = setOf(
            RenderCommandKind.HYPERJUMP,
            RenderCommandKind.REQUEST_LANDING,
            RenderCommandKind.COMPLETE_LANDING,
            RenderCommandKind.TAKEOFF,
            RenderCommandKind.ENTER_FACILITY,
            RenderCommandKind.LEAVE_FACILITY,
        )
        val MARKET_COMMANDS = setOf(
            RenderCommandKind.BUY_MARKET_ITEM,
            RenderCommandKind.SELL_MARKET_ITEM,
        )
        val INTERACTION_COMMANDS = setOf(
            RenderCommandKind.START_HUB_DIALOGUE,
            RenderCommandKind.CHOOSE_DIALOGUE,
            RenderCommandKind.CLOSE_DIALOGUE,
            RenderCommandKind.ACCEPT_ACTIVITY,
            RenderCommandKind.CHOOSE_ACTIVITY,
            RenderCommandKind.TURN_IN_ACTIVITY,
            RenderCommandKind.REFUEL,
        ) + MARKET_COMMANDS
        val SESSION_COMMANDS = setOf(
            RenderCommandKind.CHOOSE_DIALOGUE,
            RenderCommandKind.CLOSE_DIALOGUE,
        )
        val CHOICE_COMMANDS = setOf(
            RenderCommandKind.CHOOSE_DIALOGUE,
            RenderCommandKind.CHOOSE_ACTIVITY,
        )
        val TARGET_COMMANDS = LOCATION_COMMANDS + MARKET_COMMANDS + setOf(
            RenderCommandKind.SET_WEAPON_TARGET,
            RenderCommandKind.START_COMBAT,
            RenderCommandKind.ACCEPT_ACTIVITY,
            RenderCommandKind.CHOOSE_ACTIVITY,
            RenderCommandKind.TURN_IN_ACTIVITY,
        ) - setOf(RenderCommandKind.TAKEOFF, RenderCommandKind.LEAVE_FACILITY)
    }
}
