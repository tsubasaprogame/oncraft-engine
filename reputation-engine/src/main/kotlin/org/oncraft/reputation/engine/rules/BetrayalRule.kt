package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.BetrayalEvent
import org.oncraft.event.model.GameEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/**
 * Правило BetrayalEvent: witness-свидетели обновляют factionOpinions об attacker'е.
 *
 * Событие генерируется при same-faction attack:
 * attacker.faction == victim.faction (внутрифракционная атака).
 *
 * Правила:
 * - attacker НЕ пишет в свой own factionOpinions.
 * - witnesses той же фракции, что victim → обновляют мнение о фракции attacker'а.
 * - Delta: witness faction = -30 (предательство — серьёзное событие).
 *
 * Witness system:
 * - Приходит через ReputationContext.witnesses.
 * - Каждый witness обновляет свой factionOpinions["pirates"] -= 30.
 * - NPC в других системах (не в witnesses) не получают delta.
 *
 * Различие с ShipKilledRule:
 * - ShipKilledRule: cross-faction kill → -25
 * - BetrayalRule: same-faction attack → -30 (сильнее — предательство)
 */
class BetrayalRule : ReputationRule {

    override val id: String = "betrayal"

    override fun appliesTo(event: GameEvent): Boolean = event is BetrayalEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as BetrayalEvent

        // Skip: self-betrayal (невозможно).
        if (e.attackerId == e.victimId) {
            return ReputationDelta.EMPTY
        }

        // Skip: нет faction.
        if (e.faction == null) {
            return ReputationDelta.EMPTY
        }

        // Skip: attackers and victims must be same faction (by definition of betrayal).
        val attackerFaction = context.shooterFaction
        if (attackerFaction != e.faction) {
            return ReputationDelta.EMPTY
        }

        // Witnesses: только те, кто той же фракции, что victim (= attacker faction).
        // Они обновляют своё мнение о фракции attacker'а.
        val witnessChanges = context.witnesses
            .filter { it.factionId == e.faction }
            .associate { it.instanceId to -30 }

        if (witnessChanges.isEmpty()) {
            return ReputationDelta.EMPTY
        }

        return ReputationDelta(witnessChanges, "betrayal_witness")
    }
}
