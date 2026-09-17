package org.oncraft.engine.loader

import org.oncraft.core.errors.Result
import org.oncraft.engine.action.EngineException
import org.oncraft.quest.model.Quest

interface QuestLoader {
    suspend fun load(questId: String): Result<Quest>
}

class InMemoryQuestLoader(private val quests: Map<String, Quest>) : QuestLoader {
    override suspend fun load(questId: String): Result<Quest> =
        quests[questId]?.let { Result.Success(it) }
            ?: Result.Failure(EngineException("Quest not found: $questId"))
}
