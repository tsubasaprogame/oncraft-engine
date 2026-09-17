package org.oncraft.engine.action

import org.oncraft.quest.model.QuestAction
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.withParameter

class AddParameterAction(
    override val id: String,
    private val parameterId: String,
    private val initialValue: Any
) : QuestAction {
    override suspend fun execute(state: QuestState): QuestState {
        return state.withParameter(parameterId, initialValue)
    }
}
