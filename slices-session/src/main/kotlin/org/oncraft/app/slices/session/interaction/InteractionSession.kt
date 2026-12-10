package org.oncraft.app.slices.session.interaction

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueContext
import org.oncraft.dialogue.engine.DialogueEngineAPI
import org.oncraft.dialogue.engine.DialogueExecutionResult
import org.oncraft.dialogue.engine.DialogueSession
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState

data class ActivityEligibility(
    val status: Status,
    val canAccept: Boolean,
    val canTurnIn: Boolean,
) {
    enum class Status { AVAILABLE, ACTIVE, READY_TO_TURN_IN }
}

class InteractionSession(
    private val dialogues: DialogueEngineAPI,
    private val activities: ActivitySlices,
    private val actionApplier: PlayerDialogueActionApplier,
    private val players: PlayerEngine,
    private val galaxy: GalaxyEngineAPI,
    private val activityRegistry: ActivityRegistry,
    private val localPlayerId: String,
    private val transitionMutex: Mutex,
) {
    suspend fun startDialogue(dialogueId: String, npcId: String): Result<DialogueSession> =
        transitionMutex.withLock { startDialogueLocked(dialogueId, npcId) }

    suspend fun dialogueChoices(sessionId: String): Result<List<DialogueChoice>> =
        transitionMutex.withLock { dialogueChoicesLocked(sessionId) }

    suspend fun chooseDialogue(sessionId: String, choiceId: String): Result<DialogueExecutionResult> =
        transitionMutex.withLock { chooseDialogueLocked(sessionId, choiceId) }

    suspend fun closeDialogue(sessionId: String): Result<Unit> =
        transitionMutex.withLock { closeDialogueLocked(sessionId) }

    suspend fun activityEligibility(activityId: String): ActivityEligibility = transitionMutex.withLock {
        activities.awaitIdle()
        val activity = activityRegistry.get(activityId)
        val player = when (val current = players.current()) {
            is Result.Failure -> null
            is Result.Success -> current.value as? PlayerState.Active
        }
        if (activity == null || player == null) {
            return@withLock ActivityEligibility(
                ActivityEligibility.Status.AVAILABLE,
                canAccept = false,
                canTurnIn = false,
            )
        }
        val state = player.group?.stateOf(localPlayerId) ?: player.activities
        val currentFacilityId = when (val current = galaxy.current()) {
            is Result.Failure -> null
            is Result.Success -> current.value.currentFacilityId
        }
        val active = state.findActive(activityId)
        if (active != null) {
            val requiredFacilityId = activity.turnInFacilityId
                ?: activity.giverFacilityId.takeIf { activity.returnToGiver }
            return@withLock ActivityEligibility(
                status = if (active.readyToTurnIn) {
                    ActivityEligibility.Status.READY_TO_TURN_IN
                } else {
                    ActivityEligibility.Status.ACTIVE
                },
                canAccept = false,
                canTurnIn = active.readyToTurnIn &&
                    (requiredFacilityId == null || requiredFacilityId == currentFacilityId),
            )
        }
        ActivityEligibility(
            status = ActivityEligibility.Status.AVAILABLE,
            canAccept = (activity.repeatable || !state.isCompleted(activityId)) &&
                (activity.giverFacilityId == null || activity.giverFacilityId == currentFacilityId),
            canTurnIn = false,
        )
    }

    suspend fun acceptActivity(activityId: String): Result<Unit> = transitionMutex.withLock {
        activities.awaitIdle()
        acceptActivityLocked(activityId)
    }

    suspend fun chooseActivity(activityId: String, choiceId: String): Result<Unit> =
        transitionMutex.withLock { chooseActivityLocked(activityId, choiceId) }

    suspend fun turnInActivity(activityId: String): Result<Unit> = transitionMutex.withLock {
        activities.awaitIdle()
        turnInActivityLocked(activityId)
    }

    private suspend fun startDialogueLocked(dialogueId: String, npcId: String): Result<DialogueSession> {
        activities.awaitIdle()
        val facilityId = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value.currentFacilityId
                ?: return wrongLocation("Dialogue requires the player to be inside a facility")
        }
        val body = when (val current = galaxy.currentCelestialBody()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val facility = body?.facilities?.firstOrNull { it.id == facilityId }
            ?: return wrongLocation("Current facility not found: $facilityId")
        if (facility.hubDialogueId != dialogueId || facility.hubNpcId != npcId) {
            return wrongLocation("Dialogue $dialogueId with $npcId is not the hub of $facilityId")
        }
        return dialogues.start(dialogueId, npcId, localPlayerId)
    }

    private suspend fun dialogueChoicesLocked(sessionId: String): Result<List<DialogueChoice>> {
        activities.awaitIdle()
        val context = when (val current = dialogueContext()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        return Result.Success(dialogues.getActiveChoices(sessionId, context))
    }

    private suspend fun chooseDialogueLocked(
        sessionId: String,
        choiceId: String,
    ): Result<DialogueExecutionResult> {
        val context = when (val current = dialogueContext()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val execution = when (val selected = dialogues.selectChoice(sessionId, choiceId, context)) {
            is Result.Failure -> return selected
            is Result.Success -> selected.value
        }

        var failure: Result.Failure? = null
        for (action in execution.executedActions) {
            val applied = when (action) {
                is DialogueAction.StartActivity -> acceptActivityLocked(action.activityId)
                is DialogueAction.CompleteActivity -> turnInActivityLocked(action.activityId)
                else -> actionApplier.apply(action, activities.currentTick)
            }
            if (applied is Result.Failure) {
                failure = applied
                break
            }
        }
        if (execution.nextNodeId == null) {
            dialogues.closeSession(sessionId, activities.currentTick)
        }
        return failure ?: Result.Success(execution)
    }

    private fun closeDialogueLocked(sessionId: String): Result<Unit> =
        if (dialogues.closeSession(sessionId, activities.currentTick)) {
            Result.Success(Unit)
        } else {
            Result.Failure(OnCraftError.DialogueNotFound("No active session: $sessionId"))
        }

    private suspend fun acceptActivityLocked(activityId: String): Result<Unit> {
        val activity = activityRegistry.get(activityId)
            ?: return actionFailure("Activity not found: $activityId")
        val giverFacilityId = activity.giverFacilityId
        if (giverFacilityId != null) {
            val currentFacilityId = when (val current = currentFacilityId()) {
                is Result.Failure -> return current
                is Result.Success -> current.value
            }
            if (currentFacilityId != giverFacilityId) {
                return wrongLocation("Activity $activityId must be accepted at $giverFacilityId")
            }
        }
        return activityResult(activities.accept(activityId), "Cannot accept activity $activityId")
    }

    private suspend fun chooseActivityLocked(activityId: String, choiceId: String): Result<Unit> =
        activityResult(
            activities.chooseStep(activityId, choiceId),
            "Cannot choose $choiceId for activity $activityId",
        )

    private suspend fun turnInActivityLocked(activityId: String): Result<Unit> {
        val activity = activityRegistry.get(activityId)
            ?: return actionFailure("Activity not found: $activityId")
        val requiredFacilityId = activity.turnInFacilityId
            ?: activity.giverFacilityId.takeIf { activity.returnToGiver }
        if (requiredFacilityId != null) {
            val currentFacilityId = when (val current = currentFacilityId()) {
                is Result.Failure -> return current
                is Result.Success -> current.value
            }
            if (currentFacilityId != requiredFacilityId) {
                return wrongLocation("Activity $activityId must be turned in at $requiredFacilityId")
            }
        }
        return activityResult(
            activities.completeTurnIn(activityId),
            "Cannot turn in activity $activityId",
        )
    }

    private suspend fun currentFacilityId(): Result<String?> = galaxy.current().map { it.currentFacilityId }

    private suspend fun dialogueContext(): Result<DialogueContext> {
        val player = when (val current = players.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value as? PlayerState.Active
                ?: return actionFailure("Player is not active: $localPlayerId")
        }
        return Result.Success(
            DialogueContext(
                activeActivityIds = player.activities.active.keys,
                readyToTurnInActivityIds = player.activities.active.values
                    .filter { it.readyToTurnIn }
                    .map { it.activityId }
                    .toSet(),
            ),
        )
    }

    private fun activityResult(success: Boolean, message: String): Result<Unit> =
        if (success) Result.Success(Unit) else actionFailure(message)

    private fun actionFailure(message: String): Result.Failure =
        Result.Failure(OnCraftError.DialogueActionFailed(message))

    private fun wrongLocation(message: String): Result.Failure =
        Result.Failure(OnCraftError.WrongLocation(message))
}
