package org.oncraft.combat.engine

import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.EventBus
import org.oncraft.system.state.DamageOverTimeResolver
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.ScheduledTask

/**
 * Применение длительных эффектов урона (DoT) — TD-108b.
 *
 * ## Раз за боевой ход, а не каждый тик
 *
 * Копирует логику [RepairDroidTask]: **абсолютный** `tick % intervalTicks == 0`,
 * а не относительный счётчик планировщика. Причина та же — `CombatTickTask`
 * выполняется каждый тик и сбрасывает `lastRunTick`, из-за чего задачи
 * с относительным интервалом никогда бы не сработали.
 *
 * Тик DoT каждый тик дал бы 90-кратный урон за ход (90 тиков при 30 Гц) —
 * горящий корабль сгорал бы мгновенно.
 *
 * ## Приоритет 30 — после боя и регена
 *
 * - 10 — `CombatTickTask` (движение и урон выстрелов)
 * - 20 — `RepairDroidTask` (регенерация)
 * - 30 — DoT
 *
 * DoT последним: он должен видеть итог хода, а не применяться к кораблю,
 * который этот ход ещё не отлетал. Иначе горящий корабль погибал бы
 * до того, как успел сделать свой ход.
 *
 * ## Килл-кредит
 *
 * При смерти от DoT публикуется `ShipKilledEvent` с `sourceShipId` того
 * эффекта, который добил. Без этого убийство огнём не засчитывалось бы
 * ни в репутацию, ни в лут (TD-21).
 */
class DamageOverTimeTask(
    private val intervalTicksParam: Int = 90,
    private val eventBus: EventBus? = null,
) : ScheduledTask {

    override val id = "damage_over_time"
    override val priority = 30
    override val intervalTicks = intervalTicksParam
    override val enabled = true
    override val isActive = true

    override fun onTick(tick: Int, state: Any): Any {
        val systemState = state as? SystemState ?: return state
        if (systemState.tick % intervalTicksParam.toLong() != 0L) {
            return state
        }

        // Ни одного корабля с эффектами — не тратим аллокации на mapValues.
        if (systemState.ships.values.none { it.effects.isNotEmpty() }) {
            return state
        }

        // Детерминизм: обход в порядке shipId, а не в порядке Map.
        // Иначе два прогона одного боя могли бы разойтись при одновременной
        // смерти нескольких кораблей (порядок публикации событий).
        val ordered = systemState.ships.entries.sortedBy { it.key }
        val updated = LinkedHashMap<String, ShipInSpace>(ordered.size)
        for ((shipId, ship) in ordered) {
            val result = DamageOverTimeResolver.apply(ship)
            updated[shipId] = result.ship
            val killer = result.killerId
            if (result.died && killer != null) {
                eventBus?.publish(
                    org.oncraft.event.model.ShipKilledEvent(
                        eventId = EventFactory.nextId(),
                        timestampMs = EventFactory.at(systemState.tick),
                        shooterId = killer,
                        targetId = shipId,
                        targetFaction = ship.faction,
                        systemId = systemState.systemId,
                    )
                )
            }
        }

        return systemState.copy(ships = updated)
    }
}
