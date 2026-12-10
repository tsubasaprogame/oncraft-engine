package org.oncraft.dialogue.engine

import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueState

/**
 * Интерфейс движка диалогов.
 */
interface DialogueEngineAPI {

    /**
     * Начать диалог с NPC.
     * @return Result<DialogueState> с сессией у startNodeId
     */
    fun start(
        dialogueId: String,
        npcId: String,
        playerId: String = "local_player",
    ): Result<DialogueSession>

    /**
     * Получить сессию диалога по ID.
     */
    fun getSession(sessionId: String): DialogueSession?

    /**
     * Получить доступные варианты для выбора в текущей сессии.
     * Фильтрует по условиям, которые уже выполнены (flags, etc).
     */
    fun getActiveChoices(sessionId: String, context: DialogueContext): List<DialogueChoice>

    /**
     * Выполнить выбор в диалоге.
     * Переходит к nextNodeId, собирает действия для выполнения.
     * @return Result<DialogueExecutionResult> с actions, которые нужно выполнить
     */
    fun selectChoice(
        sessionId: String,
        choiceId: String,
        context: DialogueContext
    ): Result<DialogueExecutionResult>

    /**
     * Закрыть сессию диалога.
     */
    fun closeSession(sessionId: String, tick: Long = 0L): Boolean

    /**
     * Все активные сессии.
     */
    fun activeSessions(): List<DialogueSession>
}
