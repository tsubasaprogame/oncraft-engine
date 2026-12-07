package org.oncraft.dialogue.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueCondition
import org.oncraft.dialogue.model.DialogueState
import java.util.UUID

/**
 * Сессия диалога — активный разговор с NPC.
 */
data class DialogueSession(
    val sessionId: String,
    val dialogueId: String,
    val npcId: String,
    val playerId: String = "local_player",
    val dialogue: org.oncraft.dialogue.model.Dialogue,
    val state: DialogueState
)

/**
 * Движок диалогов.
 *
 * Управляет сессиями диалогов, оценивает условия, собирает действия.
 * НЕ выполняет действия напрямую — возвращает список для выполнения
 * через app-слой (который знает :player-model, :mission-model, и т.д.).
 *
 * Иммутабельный: каждый вызов selectChoice обновляет
 * внутреннюю сессию и возвращает новый DialogueState.
 */
class DialogueEngine(
    private val registry: DialogueRegistry,
    private val eventBus: org.oncraft.event.model.EventBus? = null
) : DialogueEngineAPI {

    private val sessions = mutableMapOf<String, DialogueSession>()

    override fun start(
        dialogueId: String,
        npcId: String,
        playerId: String,
    ): Result<DialogueSession> {
        val dialogue = registry.get(dialogueId)
            ?: return Result.Failure(OnCraftError.DialogueNotFound("Dialogue not found: $dialogueId"))

        val startNode = dialogue.startNode()
        val state = DialogueState.start(dialogue)
        val sessionId = UUID.randomUUID().toString()

        sessions[sessionId] = DialogueSession(
            sessionId = sessionId,
            dialogueId = dialogueId,
            npcId = npcId,
            playerId = playerId,
            dialogue = dialogue,
            state = state
        )

        return Result.Success(sessions[sessionId]!!)
    }

    override fun getSession(sessionId: String): DialogueSession? = sessions[sessionId]

    override fun getActiveChoices(
        sessionId: String,
        context: DialogueContext
    ): List<DialogueChoice> {
        val session = sessions[sessionId]
            ?: return emptyList()

        val node = session.dialogue.findNode(session.state.currentNodeId)
            ?: return emptyList()

        return node.choices.filter { choice ->
            isConditionMet(choice.conditions, context)
        }
    }

    override fun selectChoice(
        sessionId: String,
        choiceId: String,
        context: DialogueContext
    ): Result<DialogueExecutionResult> {
        val session = sessions[sessionId]
            ?: return Result.Failure(
                OnCraftError.DialogueNotFound("No active session: $sessionId")
            )

        val node = session.dialogue.findNode(session.state.currentNodeId)
            ?: return Result.Failure(
                OnCraftError.DialogueNodeNotFound(
                    "Node not found: ${session.state.currentNodeId}"
                )
            )

        val choice = node.choices.find { it.id == choiceId }
            ?: return Result.Failure(
                OnCraftError.DialogueChoiceNotFound("Choice not found: $choiceId")
            )

        if (!isConditionMet(choice.conditions, context)) {
            return Result.Failure(
                OnCraftError.DialogueConditionFailed("Condition not met for choice: $choiceId")
            )
        }

        val nextNodeId = choice.nextNodeId
        val newState = nextNodeId?.let { session.state.moveTo(it) } ?: session.state

        // Collect actions from the new node's onEnterActions
        val nextNode = nextNodeId?.let { session.dialogue.findNode(it) }
        val actionsToExecute = mutableListOf<DialogueAction>()
        nextNode?.onEnterActions?.let { actionsToExecute.addAll(it) }

        // Collect actions from the choice itself
        actionsToExecute.addAll(choice.actions)

        // Update session
        val updatedSession = session.copy(state = newState)
        sessions[sessionId] = updatedSession

        return Result.Success(
            DialogueExecutionResult(
                session = updatedSession.state,
                executedActions = actionsToExecute,
                nextNodeId = nextNodeId
            )
        )
    }

    override fun closeSession(sessionId: String, tick: Long): Boolean {
        val session = sessions[sessionId]
        if (session != null && eventBus != null) {
            eventBus.publish(
                org.oncraft.event.model.DialogueCompletedEvent(
                    eventId = org.oncraft.event.model.EventFactory.nextId(),
                    timestampMs = org.oncraft.event.model.EventFactory.at(tick),
                    playerId = session.playerId,
                    npcId = session.npcId,
                    dialogueId = session.dialogueId,
                )
            )
        }
        return sessions.remove(sessionId) != null
    }

    override fun activeSessions(): List<DialogueSession> = sessions.values.toList()

    // ---- private ----

    /**
     * Проверить, выполнены ли условия.
     * Проверяет простые условия через context (flags, completed dialogues).
     * Для сложных формул — возвращает true (делегирование app-слою).
     */
    private fun isConditionMet(
        conditions: List<DialogueCondition>,
        context: DialogueContext
    ): Boolean {
        if (conditions.isEmpty()) return true

        return conditions.all { condition ->
            val raw = condition.expression.trim()
            // TD-21.6-e: поддержка negation через префикс "!".
            val negate = raw.startsWith("!")
            val expr = if (negate) raw.removePrefix("!").trim() else raw

            val result = when {
                expr.startsWith("flag.") -> {
                    val flagId = expr.removePrefix("flag.").trim()
                    context.flags[flagId] == true
                }
                expr.startsWith("dialogue.") -> {
                    val dialogueId = expr.removePrefix("dialogue.").trim()
                    dialogueId in context.completedDialogueIds
                }
                // TD-21.6-e: activity-based conditions.
                expr.startsWith("activity.active.") -> {
                    val id = expr.removePrefix("activity.active.").trim()
                    id in context.activeActivityIds
                }
                expr.startsWith("activity.ready.") -> {
                    val id = expr.removePrefix("activity.ready.").trim()
                    id in context.readyToTurnInActivityIds
                }
                else -> true
            }

            if (negate) !result else result
        }
    }
}
