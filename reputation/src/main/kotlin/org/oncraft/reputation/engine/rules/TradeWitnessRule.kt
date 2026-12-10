package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.TradeCompletedEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/**
 * Правило TradeCompletedEvent: witness-свидетели обновляют factionOpinions о фракции игрока.
 *
 * Правила:
 * - Skip если marketFaction == "player" (игрок не может торговать сам с собой).
 * - Skip если marketFaction == null.
 * - witnesses той же фракции, что market → обновляют мнение о фракции игрока ("player").
 * - Delta: witness faction = +1 (мягкий сигнал — торговля).
 *
 * Witness system:
 * - Приходит через ReputationContext.witnesses.
 * - Каждый witness обновляет свой factionOpinions["player"] += 1.
 * - NPC в других системах (не в witnesses) не получают delta.
 *
 * Различие с PlayerState.reputation:
 * - PlayerState.reputation[factionId] — отношение игрока к фракции (игрок → NPC).
 * - factionOpinions["player"] — отношение NPC к фракции игрока (NPC → игрок).
 * Это разные матрицы, не путаются.
 */
class TradeWitnessRule : ReputationRule {

    override val id: String = "trade_completed"

    override fun appliesTo(event: GameEvent): Boolean = event is TradeCompletedEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as TradeCompletedEvent

        // Skip: player faction — игрок не может торговать сам с собой.
        if (e.marketFaction == "player") {
            return ReputationDelta.EMPTY
        }

        // Skip: нет factionId у рынка.
        if (e.marketFaction == null) {
            return ReputationDelta.EMPTY
        }

        // Witnesses: только те, кто той же фракции, что market.
        // Они обновляют своё мнение о фракции игрока.
        val witnessChanges = context.witnesses
            .filter { it.factionId == e.marketFaction }
            .associate { it.instanceId to 1 }

        if (witnessChanges.isEmpty()) {
            return ReputationDelta.EMPTY
        }

        return ReputationDelta(witnessChanges, "trade_witness")
    }
}
