package org.oncraft.engine.state

import org.oncraft.quest.model.QuestState

data class StateTransition(
    val from: QuestState,
    val to: QuestState,
    val transitionId: String,
    val actions: List<String> = emptyList()
)
