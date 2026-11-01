package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule
import org.oncraft.reputation.model.ReputationThresholds

/**
 * Убийство корабля фракции → штраф к репутации игрока с этой фракцией.
 *
 * ## Модель (2026-10-25, зафиксированная владельцем)
 *
 * - **База:** [ReputationThresholds.KILL_PENALTY] (-10) к фракции жертвы.
 *   Начисляется **всегда**, если жертва чужой фракции.
 * - **Свидетели:** дополнительно [ReputationThresholds.WITNESS_PENALTY] (-5),
 *   если убийство видел хоть один NPC той же фракции.
 *
 * Раньше здесь было «-25 каждому свидетелю» — при десяти свидетелях это
 * давало -250, то есть неограниченный штраф за одно событие. Теперь штраф
 * ограничен и предсказуем: одно убийство = -10, со свидетелем -15.
 *
 * ## Почему штраф идёт фракции, а не лично
 *
 * Ключ `changes` — это **factionId**, а не instanceId свидетеля. Фракция
 * реагирует целиком: убийца одного пирата не должен оставаться «своим»
 * для остальных только потому, что те не видели.
 */
class ShipKilledRule : ReputationRule {

    override val id: String = "ship_killed"

    override fun appliesTo(event: GameEvent): Boolean = event is ShipKilledEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val e = event as ShipKilledEvent

        // Самоубийство или неизвестный убийца — штрафовать некого.
        if (e.shooterId == e.targetId) return ReputationDelta.EMPTY

        val shooterFaction = context.shooterFaction ?: return ReputationDelta.EMPTY
        val victimFaction = context.targetFaction ?: return ReputationDelta.EMPTY

        // Внутрифракционная резня — отдельное событие (BetrayalEvent), не убийство чужого.
        if (shooterFaction == victimFaction) return ReputationDelta.EMPTY

        // Убитый пират игроком: штраф фракции жертвы.
        var penalty = ReputationThresholds.KILL_PENALTY

        // Свидетель той же фракции, что жертва, усиливает эффект.
        val hasWitness = context.witnesses.any { it.factionId == victimFaction }
        if (hasWitness) penalty += ReputationThresholds.WITNESS_PENALTY

        return ReputationDelta(mapOf(victimFaction to penalty), "ship_killed")
    }
}
