package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule
import org.oncraft.reputation.model.WitnessRef

/**
 * Правило WeaponFiredEvent: witness-свидетели обновляют factionOpinions об attacker'е.
 *
 * Правила:
 * - attacker НЕ пишет в свой own factionOpinions.
 * - witnesses той же фракции, что target → обновляют мнение о фракции attacker'а.
 * - Если attacker.faction == target.faction → skip (внутрифракционный конфликт).
 * - Delta: personal=-5, witness faction=0 (в MVP).
 *
 * MVP note:
 * - WeaponFiredRule НЕ применяет delta к factionOpinions.
 * - Только ProjectileHitRule (-2) влияет на reputation.
 * - WeaponFiredEvent остаётся для других систем (activity, debug).
 * - Правило оставлено как точка расширения для будущих фаз.
 *
 * Witness system:
 * - Приходит через ReputationContext.witnesses.
 * - Каждый witness обновляет свой factionOpinions[attackerFaction] -= 0 (MVP: no-op).
 * - NPC в других системах (не в witnesses) не получают delta.
 */
class WeaponFiredRule(
    private val personalDelta: Int = -5,
    private val witnessFactionDelta: Int = 0  // MVP: no factionOpinions from fired alone
) : ReputationRule {

    override val id: String = "weapon_fired"

    override fun appliesTo(event: GameEvent): Boolean = event is WeaponFiredEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as WeaponFiredEvent

        // MVP: WeaponFiredRule не применяет delta к factionOpinions.
        // Только ProjectileHitRule (-2) влияет на reputation.
        // WeaponFiredEvent остаётся для других систем (activity, debug).
        return ReputationDelta.EMPTY
    }
}
