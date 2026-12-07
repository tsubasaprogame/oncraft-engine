package org.oncraft.session.api.quest

interface QuestSession {
    suspend fun dispatch(command: QuestCommand): QuestOutcome
    suspend fun snapshot(activityId: String): QuestSnapshot
}

sealed interface QuestCommand {
    val commandId: String
    val activityId: String
    val expectedRevision: Long

    data class Accept(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
    ) : QuestCommand

    data class Choose(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val choiceId: String,
    ) : QuestCommand

    data class SubmitInput(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val value: String,
    ) : QuestCommand

    data class CompleteMinigame(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val outcome: String,
    ) : QuestCommand

    data class Abandon(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
    ) : QuestCommand

    data class Restart(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
    ) : QuestCommand

    data class ToggleTracked(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
    ) : QuestCommand

    data class CompleteTurnIn(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
    ) : QuestCommand

    data class AdvanceHour(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val totalHoursElapsed: Long,
    ) : QuestCommand
}

data class QuestOutcome(
    val commandId: String,
    val accepted: Boolean,
    val revision: Long,
    val rejection: QuestRejection? = null,
)

enum class QuestRejection {
    STALE_REVISION,
    DUPLICATE_CONFLICT,
    COMMAND_REJECTED,
}

enum class QuestStatus {
    NOT_STARTED,
    ACTIVE,
    COMPLETED,
}

data class QuestChoice(
    val id: String,
    val text: String,
    val kind: String,
    val available: Boolean,
    val hideIfLocked: Boolean,
)

data class QuestSnapshot(
    val activityId: String,
    val revision: Long,
    val status: QuestStatus,
    val currentStepId: String?,
    val questStats: Map<String, Int>,
    val stringStats: Map<String, String>,
    val flags: Set<String>,
    val credits: Long,
    val choices: List<QuestChoice>,
    val tracked: Boolean = false,
    val readyToTurnIn: Boolean = false,
    val progress: Int = 0,
)
