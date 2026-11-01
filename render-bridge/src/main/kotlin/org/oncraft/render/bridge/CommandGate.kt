package org.oncraft.render.bridge

import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueExecutionResult
import org.oncraft.dialogue.engine.DialogueSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.SlotType
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase

data class PendingLanding(val targetId: String, val requestTick: Long)

/** Network threads submit; only the game thread drains at a tick boundary. */
class CommandGate(
    private val locationTransitions: LocationTransitionService? = null,
    private val interactions: InteractionSession? = null,
    private val galaxy: GalaxyEngineAPI? = null,
) {
    private val lock = Any()
    private val pending = LinkedHashMap<String, RenderCommand>()
    private val inFlight = mutableSetOf<String>()
    private val completed = LinkedHashMap<String, CommandAck>()
    private val locationCommandIds = mutableSetOf<String>()
    private val interactionCommandIds = mutableSetOf<String>()
    private val completionLandings = mutableMapOf<String, PendingLanding?>()
    private var landing: PendingLanding? = null
    private var landingInvalidated = false
    private var activeDialogueSessionId: String? = null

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
            val completionLanding = if (command.kind == RenderCommandKind.COMPLETE_LANDING) {
                val requested = landing
                if (requested != null) {
                    landing = null
                    landingInvalidated = true
                }
                requested
            } else {
                null
            }
            val validation = validate(command)
            if (validation != null) {
                completed[command.commandId] = validation
                return validation
            }
            if (command.kind == RenderCommandKind.COMPLETE_LANDING) {
                completionLandings[command.commandId] = completionLanding
            }
            if (command.kind in LOCATION_COMMANDS) locationCommandIds += command.commandId
            if (command.kind in INTERACTION_COMMANDS) interactionCommandIds += command.commandId
            pending[command.commandId] = command
            return null
        }
    }

    fun pendingLanding(): PendingLanding? = synchronized(lock) { landing }

    fun activeDialogueSessionId(): String? = synchronized(lock) { activeDialogueSessionId }

    internal fun consumeLandingInvalidation(): Boolean = synchronized(lock) {
        val invalidated = landingInvalidated
        landingInvalidated = false
        invalidated
    }

    internal fun isLocationCommand(commandId: String): Boolean = synchronized(lock) {
        commandId in locationCommandIds
    }

    internal fun isInteractionCommand(commandId: String): Boolean = synchronized(lock) {
        commandId in interactionCommandIds
    }

    internal fun synchronizeDialogue(sessionId: String?) = synchronized(lock) {
        activeDialogueSessionId = sessionId
    }

    suspend fun drain(session: FlightSession): List<CommandAck> {
        val batch = synchronized(lock) {
            val values = pending.values.toList()
            inFlight += values.map { it.commandId }
            pending.clear()
            values
        }
        return batch.map { command ->
            val ack = when {
                command.kind == RenderCommandKind.SET_WEAPON_TARGET &&
                    session.playerShip()?.ship?.slotAt(command.slotIndex!!)?.type != SlotType.WEAPON ->
                    rejection(command.commandId, "INVALID_SLOT_INDEX")

                command.kind == RenderCommandKind.START_COMBAT &&
                    session.worldPhase != WorldPhase.PLANNING ->
                    rejection(command.commandId, "INVALID_WORLD_PHASE")

                command.kind in LOCATION_COMMANDS -> drainLocation(command, session)

                command.kind in INTERACTION_COMMANDS -> drainInteraction(command)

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
                        RenderCommandKind.SET_WEAPON_TARGET ->
                            session.combatSetWeaponTarget(command.slotIndex!!, command.targetId)
                        RenderCommandKind.CLEAR_WEAPON_TARGET ->
                            session.combatSetWeaponTarget(command.slotIndex!!, null)
                        else -> error("Location command dispatched outside location handler")
                    }
                    resultAck(command.commandId, result)
                }
            }
            synchronized(lock) {
                completed[command.commandId] = ack
                inFlight -= command.commandId
            }
            ack
        }
    }

    private suspend fun drainInteraction(command: RenderCommand): CommandAck {
        val handler = interactions ?: return rejection(command.commandId, "INTERACTION_UNAVAILABLE")
        val result: Result<*> = when (command.kind) {
            RenderCommandKind.START_HUB_DIALOGUE -> {
                if (activeDialogueSessionId() != null) {
                    return CommandAck(commandId = command.commandId, accepted = true)
                }
                val engine = galaxy ?: return rejection(command.commandId, "INTERACTION_UNAVAILABLE")
                startHubDialogue(handler, engine)
            }
            RenderCommandKind.CHOOSE_DIALOGUE ->
                handler.chooseDialogue(command.sessionId!!, command.choiceId!!)
            RenderCommandKind.CLOSE_DIALOGUE -> handler.closeDialogue(command.sessionId!!)
            RenderCommandKind.ACCEPT_ACTIVITY -> handler.acceptActivity(command.targetId!!)
            RenderCommandKind.CHOOSE_ACTIVITY ->
                handler.chooseActivity(command.targetId!!, command.choiceId!!)
            RenderCommandKind.TURN_IN_ACTIVITY -> handler.turnInActivity(command.targetId!!)
            else -> error("Not an interaction command: ${command.kind}")
        }
        if (result is Result.Success) {
            synchronized(lock) {
                when (command.kind) {
                    RenderCommandKind.START_HUB_DIALOGUE ->
                        activeDialogueSessionId = (result.value as DialogueSession).sessionId
                    RenderCommandKind.CHOOSE_DIALOGUE -> {
                        val execution = result.value as DialogueExecutionResult
                        if (execution.nextNodeId == null && activeDialogueSessionId == command.sessionId) {
                            activeDialogueSessionId = null
                        }
                    }
                    RenderCommandKind.CLOSE_DIALOGUE -> {
                        if (activeDialogueSessionId == command.sessionId) activeDialogueSessionId = null
                    }
                    else -> Unit
                }
            }
        }
        return resultAck(command.commandId, result)
    }

    private suspend fun startHubDialogue(
        handler: InteractionSession,
        galaxy: GalaxyEngineAPI,
    ): Result<DialogueSession> {
        val facilityId = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value.currentFacilityId
                ?: return Result.Failure(OnCraftError.WrongLocation("Dialogue requires a facility"))
        }
        val body = when (val current = galaxy.currentCelestialBody()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val facility = body?.facilities?.firstOrNull { it.id == facilityId }
            ?: return Result.Failure(OnCraftError.WrongLocation("Current facility not found: $facilityId"))
        val dialogueId = facility.hubDialogueId
        val npcId = facility.hubNpcId
        if (dialogueId == null || npcId == null) {
            return Result.Failure(OnCraftError.WrongLocation("Facility has no hub dialogue: $facilityId"))
        }
        return handler.startDialogue(dialogueId, npcId)
    }

    private suspend fun drainLocation(command: RenderCommand, session: FlightSession): CommandAck {
        val completionLanding = if (command.kind == RenderCommandKind.COMPLETE_LANDING) {
            synchronized(lock) { completionLandings.remove(command.commandId) }
        } else {
            null
        }
        val transitions = locationTransitions
            ?: return rejection(command.commandId, "LOCATION_UNAVAILABLE")
        val ack = when (command.kind) {
            RenderCommandKind.REQUEST_LANDING -> {
                when {
                    synchronized(lock) { landing != null } ->
                        rejection(command.commandId, "LANDING_IN_PROGRESS")
                    session.worldPhase != WorldPhase.PLANNING ->
                        rejection(command.commandId, "INVALID_WORLD_PHASE")
                    else -> {
                        val targetId = command.targetId!!
                        val result = transitions.plan(targetId)
                        if (result is Result.Success) {
                            synchronized(lock) {
                                landing = PendingLanding(targetId, session.gameTime.tick)
                            }
                        }
                        resultAck(command.commandId, result)
                    }
                }
            }

            RenderCommandKind.COMPLETE_LANDING -> when {
                completionLanding == null || completionLanding.targetId != command.targetId ->
                    rejection(command.commandId, "INVALID_LANDING_SEQUENCE")
                session.worldPhase != WorldPhase.PLANNING ->
                    rejection(command.commandId, "INVALID_WORLD_PHASE")
                session.gameTime.tick - completionLanding.requestTick < LANDING_TICKS ->
                    rejection(command.commandId, "LANDING_NOT_READY")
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
        val sessionId = synchronized(lock) {
            val active = activeDialogueSessionId
            activeDialogueSessionId = null
            active
        } ?: return
        interactions?.closeDialogue(sessionId)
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
            command.kind in SESSION_COMMANDS && command.sessionId.isNullOrBlank() -> "INVALID_SESSION_ID"
            command.kind in CHOICE_COMMANDS && command.choiceId.isNullOrBlank() -> "INVALID_CHOICE_ID"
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
        const val LANDING_TICKS = 90L
        val LOCATION_COMMANDS = setOf(
            RenderCommandKind.REQUEST_LANDING,
            RenderCommandKind.COMPLETE_LANDING,
            RenderCommandKind.TAKEOFF,
            RenderCommandKind.ENTER_FACILITY,
            RenderCommandKind.LEAVE_FACILITY,
        )
        val INTERACTION_COMMANDS = setOf(
            RenderCommandKind.START_HUB_DIALOGUE,
            RenderCommandKind.CHOOSE_DIALOGUE,
            RenderCommandKind.CLOSE_DIALOGUE,
            RenderCommandKind.ACCEPT_ACTIVITY,
            RenderCommandKind.CHOOSE_ACTIVITY,
            RenderCommandKind.TURN_IN_ACTIVITY,
        )
        val SESSION_COMMANDS = setOf(
            RenderCommandKind.CHOOSE_DIALOGUE,
            RenderCommandKind.CLOSE_DIALOGUE,
        )
        val CHOICE_COMMANDS = setOf(
            RenderCommandKind.CHOOSE_DIALOGUE,
            RenderCommandKind.CHOOSE_ACTIVITY,
        )
        val TARGET_COMMANDS = LOCATION_COMMANDS + setOf(
            RenderCommandKind.SET_WEAPON_TARGET,
            RenderCommandKind.START_COMBAT,
            RenderCommandKind.ACCEPT_ACTIVITY,
            RenderCommandKind.CHOOSE_ACTIVITY,
            RenderCommandKind.TURN_IN_ACTIVITY,
        ) - setOf(RenderCommandKind.TAKEOFF, RenderCommandKind.LEAVE_FACILITY)
    }
}
