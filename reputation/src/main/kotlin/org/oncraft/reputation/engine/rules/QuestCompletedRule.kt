package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.QuestCompletedEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/**
 * Квест выполнен: +20 к фракции, выдавшей квест.
 *
 * factionIdProvider — провайдер factionId по questId.
 * Передаётся в :app при регистрации правила.
 * Если провайдер возвращает null — delta пустая.
 */
class QuestCompletedRule(
    private val factionBonus: Int = 20,
    private val factionIdProvider: (questId: String) -> String? = { null }
) : ReputationRule {

    override val id: String = "quest_completed"

    override fun appliesTo(event: GameEvent): Boolean = event is QuestCompletedEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as QuestCompletedEvent
        val factionId = factionIdProvider(e.questId) ?: return ReputationDelta.EMPTY
        return ReputationDelta(mapOf(factionId to factionBonus), "quest_completed")
    }
}
