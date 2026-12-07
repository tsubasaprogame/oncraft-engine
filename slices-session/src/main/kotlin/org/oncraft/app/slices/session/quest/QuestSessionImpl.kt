package org.oncraft.app.slices.session.quest

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.Result
import org.oncraft.event.model.TimeHourPassedEvent
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestChoice
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestRejection
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus

class QuestSessionImpl(
    private val activities: ActivitySlices,
    private val activityEngine: ActivityEngine,
    private val registry: ActivityRegistry,
    private val playerEngine: PlayerEngine,
    private val playerId: String,
    private val itemChecker: ItemChecker,
) : QuestSession {

    private val mutex = Mutex()
    private val processed = mutableMapOf<String, ProcessedCommand>()

    override suspend fun dispatch(command: QuestCommand): QuestOutcome = mutex.withLock {
        processed[command.commandId]?.let { previous ->
            if (previous.command == command) return@withLock previous.outcome
            return@withLock QuestOutcome(
                commandId = command.commandId,
                accepted = false,
                revision = currentRevision(),
                rejection = QuestRejection.DUPLICATE_CONFLICT,
            )
        }

        val revision = currentRevision()
        if (command.expectedRevision != revision) {
            return@withLock QuestOutcome(
                commandId = command.commandId,
                accepted = false,
                revision = revision,
                rejection = QuestRejection.STALE_REVISION,
            )
        }

        val accepted = when (command) {
            is QuestCommand.Accept -> activities.accept(command.activityId)
            is QuestCommand.Choose -> activities.chooseStep(command.activityId, command.choiceId)
            is QuestCommand.SubmitInput -> activities.submitInput(command.activityId, command.value)
            is QuestCommand.CompleteMinigame ->
                activities.completeMinigame(command.activityId, command.outcome)
            is QuestCommand.Abandon -> activities.abandon(command.activityId)
            is QuestCommand.Restart -> registry.get(command.activityId)
                ?.let { activity -> activities.restart(command.activityId, activity) }
                ?: false
            is QuestCommand.ToggleTracked -> activities.toggleTracked(command.activityId)
            is QuestCommand.CompleteTurnIn -> activities.completeTurnIn(command.activityId)
            is QuestCommand.AdvanceHour -> {
                val currentTick = activities.currentTick + 1
                activities.currentTick = currentTick
                activities.enqueue(
                    TimeHourPassedEvent(
                        eventId = command.commandId,
                        timestampMs = 0L,
                        currentTick = currentTick,
                        totalHoursElapsed = command.totalHoursElapsed,
                    )
                )
                activities.awaitIdle()
                true
            }
        }
        val outcome = QuestOutcome(
            commandId = command.commandId,
            accepted = accepted,
            revision = currentRevision(),
            rejection = if (accepted) null else QuestRejection.COMMAND_REJECTED,
        )
        processed[command.commandId] = ProcessedCommand(command, outcome)
        outcome
    }

    override suspend fun snapshot(activityId: String): QuestSnapshot = mutex.withLock {
        val player = playerState()
        val state = activityState(player)
        val active = state.findActive(activityId)
        val activity = registry.get(activityId)
        val step = active?.let { current ->
            activity?.steps?.firstOrNull { it.id == current.currentStepId }
        }
        val choices = if (active == null || activity == null || step == null) {
            emptyList()
        } else {
            step.choices.map { choice ->
                QuestChoice(
                    id = choice.id,
                    text = choice.text,
                    kind = choice.kind.name,
                    available = activityEngine.isChoiceAvailable(
                        activity = activity,
                        active = active,
                        choice = choice,
                        playerFlags = player.flags,
                        itemHeldProvider = { itemId, source ->
                            source == "player" && itemChecker.hasItem(itemId, 1)
                        },
                        visitedStepsProvider = { stepId -> active.visitCount(stepId) > 0 },
                    ),
                    hideIfLocked = choice.hideIfLocked,
                )
            }
        }
        QuestSnapshot(
            activityId = activityId,
            revision = player.version,
            status = when {
                active != null -> QuestStatus.ACTIVE
                state.isCompleted(activityId) -> QuestStatus.COMPLETED
                else -> QuestStatus.NOT_STARTED
            },
            currentStepId = active?.currentStepId,
            questStats = active?.questStats ?: emptyMap(),
            stringStats = active?.stringStats ?: emptyMap(),
            flags = player.flags,
            credits = player.credits,
            choices = choices,
            tracked = active?.tracked ?: false,
            readyToTurnIn = active?.readyToTurnIn ?: false,
            progress = active?.progress ?: 0,
        )
    }

    private suspend fun currentRevision(): Long = playerState().version

    private suspend fun playerState(): PlayerState.Active =
        when (val result = playerEngine.current()) {
            is Result.Success -> result.value as? PlayerState.Active
                ?: error("QuestSession requires active PlayerState")
            is Result.Failure -> error("PlayerState unavailable: ${result.error.message}")
        }

    private fun activityState(player: PlayerState.Active): ActivityState =
        player.group?.stateOf(playerId) ?: player.activities

    private data class ProcessedCommand(
        val command: QuestCommand,
        val outcome: QuestOutcome,
    )
}
