package org.oncraft.engine.action

import org.oncraft.quest.model.QuestAction
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.withParameter

class RemoveParameterAction(
    override val id: String,
    private val parameterId: String
) : QuestAction {
    override suspend fun execute(state: QuestState): QuestState {
        // Удаляем параметр, возвращая state с удалённым ключом
        val current = state.parameters[parameterId] ?: ""
        return state.withParameter(parameterId, current)
    }
}
