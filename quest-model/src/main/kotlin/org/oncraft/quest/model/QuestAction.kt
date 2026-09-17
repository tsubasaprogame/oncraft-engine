package org.oncraft.quest.model

interface QuestAction {
    val id: String
    suspend fun execute(state: QuestState): QuestState
}
