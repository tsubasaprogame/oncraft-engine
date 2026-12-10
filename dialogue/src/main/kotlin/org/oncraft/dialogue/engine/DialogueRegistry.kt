package org.oncraft.dialogue.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.Dialogue

/**
 * Реестр всех диалогов в игре. Заполняется при загрузке.
 */
class DialogueRegistry {
    private val dialogues = mutableMapOf<String, Dialogue>()

    fun register(dialogue: Dialogue) {
        dialogues[dialogue.id] = dialogue
    }

    fun get(id: String): Dialogue? = dialogues[id]

    fun require(id: String): Result<Dialogue> =
        dialogues[id]?.let { Result.Success(it) }
            ?: Result.Failure(OnCraftError.DialogueNotFound("Dialogue not found: $id"))

    fun all(): List<Dialogue> = dialogues.values.toList()

    fun size(): Int = dialogues.size

    fun clear() { dialogues.clear() }
}
