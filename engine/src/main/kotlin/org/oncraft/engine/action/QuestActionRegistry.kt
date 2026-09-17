package org.oncraft.engine.action

import org.oncraft.core.errors.OnCraftError
import org.oncraft.quest.model.QuestAction
import org.oncraft.quest.model.QuestState

class QuestActionRegistry {
    private val actions = mutableMapOf<String, QuestAction>()

    fun register(action: QuestAction) {
        actions[action.id] = action
    }

    fun get(id: String): QuestAction? = actions[id]

    fun require(id: String): QuestAction =
        actions[id] ?: throw EngineException("Unknown action: $id")

    suspend fun execute(id: String, state: QuestState): QuestState =
        require(id).execute(state)

    /**
     * Returns all registered action IDs. Used for quest validation.
     */
    fun allIds(): Set<String> = actions.keys.toSet()
}

class EngineException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)
