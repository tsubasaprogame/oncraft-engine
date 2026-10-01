package org.oncraft.dialogue.engine

/**
 * Абстракция контекста для оценки условий и выполнения действий.
 * Отделяет :dialogue-engine от :player-model, :mission-model, :galaxy-model.
 */
data class DialogueContext(
    val credits: Int = 0,
    val items: Map<String, Int> = emptyMap(),
    val reputation: Map<String, Int> = emptyMap(),
    val completedDialogueIds: Set<String> = emptySet(),
    val flags: Map<String, Boolean> = emptyMap(),
    val systemsUnlocked: Set<String> = emptySet(),
    // TD-21.6-e: activity conditions без зависимости от :activity-model.
    val activeActivityIds: Set<String> = emptySet(),
    val readyToTurnInActivityIds: Set<String> = emptySet(),
) {
    companion object {
        val EMPTY = DialogueContext()
    }
}
