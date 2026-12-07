package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule
import org.oncraft.reputation.model.WitnessRef

/**
 * Правило ProjectileHitEvent: witness-свидетели обновляют factionOpinions об attacker'е.
 *
 * Правила:
 * - attacker НЕ пишет в свой own factionOpinions.
 * - witnesses той же фракции, что target → обновляют мнение о фракции attacker'а.
 * - Если attacker.faction == target.faction → skip (внутрифракционный конфликт).
 * - Delta: personal=-10, witness faction=-2 (сильнее, чем WeaponFired, т.к. hit подтверждён).
 *
 * Witness system:
 * - Приходит через ReputationContext.witnesses.
 * - Каждый witness обновляет свой factionOpinions[attackerFaction] -= 2.
 * - NPC в других системах (не в witnesses) не получают delta.
 */
class ProjectileHitRule(
    private val personalDelta: Int = -10,
    private val witnessFactionDelta: Int = -2
) : ReputationRule {

    override val id: String = "projectile_hit"

    override fun appliesTo(event: GameEvent): Boolean = event is ProjectileHitEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as ProjectileHitEvent

        // Нужно resolve shooter/target faction из SystemState — это делает integration layer.
        val shooterFaction = context.shooterFaction ?: return ReputationDelta.EMPTY
        val targetFaction = context.targetFaction ?: return ReputationDelta.EMPTY

        // Skip: внутрифракционный конфликт — ничего не пишем.
        if (shooterFaction == targetFaction) {
            return ReputationDelta.EMPTY
        }

        // Witnesses: только те, кто той же фракции, что target.
        // Они обновляют своё мнение о фракции attacker'а.
        val witnessChanges = context.witnesses
            .filter { it.factionId == targetFaction }
            .associate { it.instanceId to witnessFactionDelta }

        if (witnessChanges.isEmpty()) {
            return ReputationDelta.EMPTY
        }

        return ReputationDelta(witnessChanges, "projectile_hit_witness")
    }
}
