package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPlan
import org.oncraft.combat.model.Shot
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.leadPositionFloat
import org.oncraft.space.model.resolveObjectFloat
import org.oncraft.system.state.SystemState

/**
 * Движок боя: один логический тик системы.
 *
 * Переиспользует FlightEngine для автопилота и движения.
 * Никакой стрельбы в TD-20.0.
 */
class CombatEngine(
    private val flightEngine: FlightEngine = FlightEngine(),
    private val eventBus: org.oncraft.event.model.EventBus? = null
) {
    fun tick(
        systemState: SystemState,
        map: StarSystem,
        // TD-161: регенерация должна применяться по интервалу, а не каждый тик.
        // null — старый режим (применить сейчас), используется вне боевого цикла.
        regenIntervalTicks: Int? = null,
    ): SystemState {
        // 0. c.2.7: retarget каждый тик для движущихся целей (планеты/луны).
        // Без этого корабль летит в фиксированную точку, а луна уходит.
        val retargeted = systemState.ships.mapValues { (_, ship) ->
            val objectId = ship.targetObjectId ?: return@mapValues ship
            val currentPosF = map.resolveObjectFloat(objectId, systemState.tick)
                ?: return@mapValues ship.copy(
                    targetCoordinates = null,
                    targetObjectId = null,
                    targetFloatX = null,
                    targetFloatY = null
                )
            val dx = (currentPosF.first - ship.positionFloat.first).toDouble()
            val dy = (currentPosF.second - ship.positionFloat.second).toDouble()
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            val finalPosF = if (dist < 5.0) {
                currentPosF
            } else {
                val speed = ship.velocity.magnitude
                map.leadPositionFloat(ship.positionFloat, speed, objectId, systemState.tick)
                    ?: currentPosF
            }
            ship.copy(
                targetCoordinates = Coordinates(finalPosF.first.toInt(), finalPosF.second.toInt()),
                targetFloatX = finalPosF.first,
                targetFloatY = finalPosF.second
            )
        }
        val retargetedState = systemState.copy(ships = retargeted)

        // 1. Автопилот
        val withAutopilot = retargetedState.copy(
            ships = retargetedState.ships.mapValues { (_, ship) ->
                if (ship.targetCoordinates != null) {
                    flightEngine.autopilotTick(ship, map)
                } else ship
            }
        )
        // 2. Глобальный tick
        val afterFlight = flightEngine.tick(withAutopilot, map)
        // 3. TD-22 / TD-161: repair_droid — регенерация hull.
        // БАГ (до TD-161): применялась КАЖДЫЙ тик, то есть 90 раз за боевой
        // ход (90 × repairRate). При repair_droid_mk3 (rate 5) и hull_mk3
        // (180 HP) это 450 HP за ход — корабль практически бессмертен.
        // Теперь — раз в regenIntervalTicks тиков; regenIntervalTicks = null
        // сохраняет старое поведение для вызовов вне боевого цикла.
        val shouldRegen = regenIntervalTicks?.let { systemState.tick % it.toLong() == 0L } ?: true
        if (!shouldRegen) return afterFlight
        return afterFlight.copy(
            ships = afterFlight.ships.mapValues { (_, ship) ->
                val rate = ship.ship.stats["repairRate"] ?: 0
                if (rate > 0 && ship.ship.hullHp in 1 until ship.ship.maxHullHp) {
                    ship.withShip(ship.ship.repairHull(rate))
                } else ship
            }
        )
    }

    /**
     * TD-20.1: разрешение выстрелов за такт.
     *
     * MVP: все выстрелы на первом тике RESOLVING. Всегда hit.
     * Post-MVP: per-tick, initiative, RNG.
     *
     * @return Pair(новое состояние системы с уроном, список выстрелов для визуала)
     */
    fun resolveFire(
        systemState: SystemState,
        plans: Map<String, CombatPlan>,
        weaponResolver: WeaponResolver,
        map: StarSystem
    ): Pair<SystemState, List<Shot>> {
        val rawShots = mutableListOf<Shot>()

        for ((shooterId, plan) in plans) {
            val shooter = systemState.findShip(shooterId) ?: continue
            val weapons = weaponResolver.weaponsFor(shooter.ship)
            if (weapons.isEmpty()) continue

            for (w in weapons) {
                // SR2-модель (2026-10-21): каждое оружие само выбирает цель.
                // `weaponTargets[slotIndex]` — пер-оружийное наведение;
                // нет записи — падаем на общий `plan.target` (старое поведение).
                val targetId = plan.weaponTargets[w.slotIndex] ?: plan.target ?: continue
                val target = systemState.findShip(targetId) ?: continue
                if (!target.ship.isAlive) continue

                val dx = (target.positionFloat.first - shooter.positionFloat.first).toDouble()
                val dy = (target.positionFloat.second - shooter.positionFloat.second).toDouble()
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                if (dist > w.range) continue

                rawShots += Shot(
                    shooterId = shooterId,
                    targetId = targetId,
                    damage = w.damage,
                    fromX = shooter.positionFloat.first,
                    fromY = shooter.positionFloat.second,
                    toX = target.positionFloat.first,
                    toY = target.positionFloat.second,
                    initiative = w.initiative,
                    // TD-88/§5: идентичность оружия нужна для WeaponFiredEvent.
                    // Событие публикуется в цикле применения (до урона), а не здесь:
                    // раньше оно шло дважды на выстрел, второе — без данных об оружии.
                    moduleId = w.moduleId,
                    slotIndex = w.slotIndex
                )
            }
        }

        val sorted = rawShots.sortedWith(
            compareByDescending<Shot> { it.initiative }.thenBy { it.shooterId }
        )

        var newState = systemState
        for (s in sorted) {
            val target = newState.findShip(s.targetId) ?: continue
            if (!target.ship.isAlive) continue
            val wasAlive = target.ship.isAlive

            // COMBAT-ROADMAP §5: единственная публикация WeaponFiredEvent на выстрел.
            // Раньше было две: здесь — с пустыми weaponId/slotIndex, и ещё одна
            // при формировании rawShots — с корректными. Подписчики получали
            // два события на выстрел, второе без данных об оружии.
            // Публикуется до применения урона: «оружие выстрелило» предшествует попаданию.
            eventBus?.publish(
                WeaponFiredEvent(
                    eventId = EventFactory.nextId(),
                    timestampMs = EventFactory.at(systemState.tick),
                    shooterId = s.shooterId,
                    weaponId = s.moduleId,
                    targetId = s.targetId,
                    slotIndex = s.slotIndex,
                    systemId = systemState.systemId,
                )
            )

            val damaged = target.withShip(target.ship.takeDamage(s.damage))
            newState = newState.withShip(damaged)
            // TD-80/3e-1: публикация ProjectileHitEvent (попадание).
            eventBus?.publish(
                ProjectileHitEvent(
                    eventId = EventFactory.nextId(),
                    timestampMs = EventFactory.at(systemState.tick),
                    shooterId = s.shooterId,
                    targetId = s.targetId,
                    damage = s.damage,
                    shieldAbsorbed = 0,
                    hullDamage = s.damage,
                    systemId = systemState.systemId,
                )
            )
            // TD-21: публикация ShipKilledEvent при уничтожении.
            if (wasAlive && !damaged.ship.isAlive) {
                eventBus?.publish(
                    org.oncraft.event.model.ShipKilledEvent(
                        eventId = EventFactory.nextId(),
                        timestampMs = EventFactory.at(systemState.tick),
                        shooterId = s.shooterId,
                        targetId = s.targetId,
                        targetFaction = damaged.faction,
                        systemId = systemState.systemId,
                    )
                )
            }
        }

        return newState to sorted
    }
}