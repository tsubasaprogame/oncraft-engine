package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/**
 * Правило ShipKilledEvent: witness-свидетели обновляют factionOpinions об attacker'е.
 *
 * Правила:
 * - attacker НЕ пишет в свой own factionOpinions.
 * - witnesses той же фракции, что victim → обновляют мнение о фракции attacker'а.
 * - Если attacker.faction == victim.faction → skip (внутрифракционная резня).
 * - Если shooterId == targetId → skip (самоубийство / неизвестный убийца).
 * - Delta: witness faction = -25 (серьёзное событие — уничтожение корабля).
 *
 * Witness system:
 * - Приходит через ReputationContext.witnesses.
 * - Каждый witness обновляет свой factionOpinions[attackerFaction] -= 25.
 * - NPC в других системах (не в witnesses) не получают delta.
 */
class ShipKilledRule : ReputationRule {

    override val id: String = "ship_killed"

    override fun appliesTo(event: GameEvent): Boolean = event is ShipKilledEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as ShipKilledEvent

        // Skip: shooterId == targetId (самоубийство / неизвестный убийца).
        if (e.shooterId == e.targetId) {
            return ReputationDelta.EMPTY
        }

        // Нужно resolve shooter/target faction из SystemState — это делает integration layer.
        val shooterFaction = context.shooterFaction ?: return ReputationDelta.EMPTY
        val victimFaction = context.targetFaction ?: return ReputationDelta.EMPTY

        // Skip: внутрифракционная резня — ничего не пишем.
        if (shooterFaction == victimFaction) {
            return ReputationDelta.EMPTY
        }

        // Witnesses: только те, кто той же фракции, что victim.
        // Они обновляют своё мнение о фракции attacker'а.
        val witnessChanges = context.witnesses
            .filter { it.factionId == victimFaction }
            .associate { it.instanceId to -25 }

        if (witnessChanges.isEmpty()) {
            return ReputationDelta.EMPTY
        }

        return ReputationDelta(witnessChanges, "ship_killed_witness")
    }
}
