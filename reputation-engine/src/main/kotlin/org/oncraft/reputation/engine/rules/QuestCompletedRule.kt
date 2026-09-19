package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.QuestCompletedEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/**
 * Квест выполнен: +20 к фракции, выдавшей квест (если известна).
 *
 * Веса вынести как параметры конструктора (2d-5: из JSON).
 */
class QuestCompletedRule(
    private val factionBonus: Int = 20
) : ReputationRule {

    override val id: String = "quest_completed"

    override fun appliesTo(event: GameEvent): Boolean = event is QuestCompletedEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        // QuestCompletedEvent не содержит factionId напрямую.
        // Используем playerFactionId из контекста как ближайшую эвристику.
        val changes = mutableMapOf<String, Int>()
        val faction = context.playerFactionId
        if (faction != null) {
            changes[faction] = factionBonus
        }
        return if (changes.isEmpty()) ReputationDelta.EMPTY
               else ReputationDelta(changes, "quest_completed")
    }
}
