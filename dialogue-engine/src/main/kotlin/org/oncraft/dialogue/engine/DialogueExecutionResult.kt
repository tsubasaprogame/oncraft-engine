package org.oncraft.dialogue.engine

import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueState

/**
 * Результат выполнения действий при выборе варианта диалога.
 */
data class DialogueExecutionResult(
    val session: DialogueState,
    val executedActions: List<DialogueAction>,
    val nextNodeId: String?
)
