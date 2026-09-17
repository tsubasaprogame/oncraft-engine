package org.oncraft.engine.action

import org.oncraft.quest.model.QuestAction
import org.oncraft.quest.model.QuestState

class CompositeAction(
    override val id: String,
    private val actions: List<QuestAction>
) : QuestAction {
    override suspend fun execute(state: QuestState): QuestState =
        actions.fold(state) { acc, a -> a.execute(acc) }
}
