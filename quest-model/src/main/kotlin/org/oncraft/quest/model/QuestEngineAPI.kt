package org.oncraft.quest.model

import org.oncraft.core.errors.Result

interface QuestEngineAPI {
    suspend fun start(quest: Quest): Result<QuestState>
    suspend fun current(): Result<QuestState>
    suspend fun choose(transitionId: String): Result<QuestState>
    suspend fun availableTransitions(): Result<List<Transition>>

    /**
     * Returns the currently loaded quest, or null if no quest is active.
     */
    suspend fun currentQuest(): Result<Quest?>

    /**
     * Restores a previously saved quest state.
     * Used for loading save games. The quest must match the one the state was saved for.
     */
    suspend fun restore(quest: Quest, state: QuestState): Result<QuestState>

    /**
     * Returns the currently loaded quest synchronously (no suspend).
     * Useful for event handlers that cannot suspend.
     */
    fun currentQuestSync(): Quest?
}
