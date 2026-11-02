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
import org.oncraft.system.state.DamageOverTime
import org.oncraft.system.state.DamageOverTimeResolver
import org.oncraft.system.state.SystemState

/**
 * Движок боя: один логический тик системы.
 *
 * Переиспользует FlightEngine для автопилота и движения.
 * Никакой стрельбы в TD-20.0.
 */
class CombatEngine(
    private val flightEngine: FlightEngine = FlightEngine(),
    private val eventBus: org.oncraft.event.model.EventBus? = null,
    private val confirmedHitSink: (Shot) -> Unit = {},
) {
    /**
     * TD-88: Flight engine tick only.
     *
     * Handles: retargeting + autopilot + flight engine.
     * Repair droid regen moved to RepairDroidTask (scheduler).
     */
    fun tick(
        systemState: SystemState,
        map: StarSystem,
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
        return flightEngine.tick(withAutopilot, map)
    }

    /**
     * TD-20.1: разрешение выстрелов за такт.
     *
     * MVP: все выстрелы на первом тике RESOLVING. Всегда hit.
     * Post-MVP: per-tick, initiative, RNG.
     *
     * TD-109c: выстрелы выстраиваются в очередь по `initiative` и получают
     * `delayTicks`, чтобы визуал воспроизводил их по одному в пределах окна
     * хода. Урон по-прежнему применяется сразу: разносится только картинка.
     *
     * @param resolutionTicksTotal длительность фазы RESOLVING в тиках
     *   (`CombatState.resolutionTicksTotal`, сейчас 90 = 3 с при 30 Гц).
     *   Именно в это окно укладывается весь залп.
     * @return Pair(новое состояние системы с уроном, список выстрелов для визуала)
     */
    fun resolveFire(
        systemState: SystemState,
        plans: Map<String, CombatPlan>,
        weaponResolver: WeaponResolver,
        map: StarSystem,
        resolutionTicksTotal: Int = DEFAULT_RESOLUTION_TICKS,
        moduleDurability: (String) -> Int? = { null },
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
                // Цель мертва — выстрел без перенаведения не нужен.
                // С `autoRetarget` оружие всё равно стреляет: новую цель
                // оно найдёт в моменте применения, когда станет ясно,
                // кто ещё жив к очереди этого выстрела.
                if (!target.ship.isAlive && !w.autoRetarget) continue

                val dx = (target.positionFloat.first - shooter.positionFloat.first).toDouble()
                val dy = (target.positionFloat.second - shooter.positionFloat.second).toDouble()
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                if (dist > w.range) continue

                // Промах — выстрела нет. Бросок детерминирован
                // (tick, стрелок, слот, цель): реплей даёт тот же результат.
                if (!HitRoll.hits(
                        accuracy = w.accuracy,
                        tick = systemState.tick,
                        shooterId = shooterId,
                        slotIndex = w.slotIndex,
                        targetId = targetId,
                    )
                ) {
                    continue
                }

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
                    slotIndex = w.slotIndex,
                    damageType = w.damageType,
                    applyEffect = w.applyEffect,
                    autoRetarget = w.autoRetarget,
                    rangeForRetarget = w.range,
                    knockback = w.knockback,
                )
            }
        }

        val sorted = rawShots.sortedWith(
            compareByDescending<Shot> { it.initiative }.thenBy { it.shooterId }
        )

        // TD-109c: очередь залпа.
        //
        // Весь залп раскладывается по окну разрешения хода равными шагами:
        // при 6 выстрелах и 90 тиках шаг = 15 тиков (0.5 с), последний
        // выстрел идёт на тике 75 — внутри окна, а не за его границей.
        //
        // `resolutionTicksTotal` может быть меньше числа выстрелов (20 оружий
        // при 10 тиках) — тогда шаг станет 0 и несколько выстрелов совпадут
        // по времени. Это допустимо: порядок всё равно задан `volleyIndex`,
        // и визуал просто отрисует их в одном кадре, как было раньше.
        val step = if (sorted.isEmpty()) {
            0
        } else {
            (resolutionTicksTotal.coerceAtLeast(0)) / sorted.size
        }
        val queued = sorted.mapIndexed { index, shot ->
            shot.copy(volleyIndex = index, delayTicks = index * step)
        }

        var newState = systemState
        for (s in queued) {
            val originalTarget = newState.findShip(s.targetId)

            // Цель погибла до этого выстрела — залп по мёртвому не идёт.
            //
            // Если у оружия `autoRetarget`, перенаводимся на ближайшего
            // живого врага в радиусе: в КР2 такое оружие не теряет залп
            // из-за того, что союзники убили цель раньше.
            val target = if (originalTarget != null && originalTarget.ship.isAlive) {
                originalTarget
            } else if (s.autoRetarget) {
                findRetarget(newState, s) ?: continue
            } else {
                continue
            }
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

            val damagedShip = target.ship.takeDamage(s.damage, s.damageType)
            val damagedBase = target.withShip(damagedShip)
            // TD-108b: эффект накладывается только при попадании и только пока
            // цель жива. Мёртвому DoT не нужен — он уже не сгорит.
            val encodedEffect = s.applyEffect
            val damaged = if (damagedShip.isAlive && encodedEffect != null) {
                parseDoT(encodedEffect, s.shooterId, s.damageType)
                    ?.let { DamageOverTimeResolver.applyEffect(damagedBase, it) }
                    ?: damagedBase
            } else {
                damagedBase
            }
            newState = newState.withShip(damaged)
            // Событие попадания должно нести РЕАЛЬНЫЕ числа после редукции:
            // раньше там было `shieldAbsorbed = 0, hullDamage = s.damage`,
            // то есть попапы показывали полный урон до щита и брони.
            val pipeline = org.oncraft.ship.model.DamagePipeline.apply(
                incoming = s.damage,
                shieldReductionPercent = target.ship.stats["shieldReduction"] ?: 0,
                hullArmor = target.ship.stats["hullArmor"] ?: 0,
                moduleArmor = target.ship.stats["armor"] ?: 0,
                typeResistancePercent = target.ship.stats[
                    "resist${s.damageType.lowercase().replaceFirstChar { it.uppercase() }}"
                ] ?: 0,
            )
            val confirmedShot = s.copy(
                targetId = target.shipId,
                toX = target.positionFloat.first,
                toY = target.positionFloat.second,
            )
            // TD-80/3e-1: публикация ProjectileHitEvent (попадание).
            eventBus?.publish(
                ProjectileHitEvent(
                    eventId = EventFactory.nextId(),
                    timestampMs = EventFactory.at(systemState.tick),
                    shooterId = confirmedShot.shooterId,
                    targetId = confirmedShot.targetId,
                    damage = confirmedShot.damage,
                    shieldAbsorbed = pipeline.shieldAbsorbed,
                    hullDamage = pipeline.hullDamage,
                    systemId = systemState.systemId,
                    knockback = confirmedShot.knockback,
                    fromX = confirmedShot.fromX,
                    fromY = confirmedShot.fromY,
                    toX = confirmedShot.toX,
                    toY = confirmedShot.toY,
                )
            )
            confirmedHitSink(confirmedShot)
            if (pipeline.hullDamage > 0 && eventBus != null) {
                val slotIndex = ModuleTargetSelector.select(
                    target = target.ship,
                    moduleDurability = moduleDurability,
                    tick = systemState.tick,
                    shooterId = s.shooterId,
                    weaponSlotIndex = s.slotIndex,
                    actualTargetId = target.shipId,
                    volleyIndex = s.volleyIndex,
                )
                if (slotIndex != null) {
                    eventBus.publish(
                        org.oncraft.event.model.ModulesWorn(
                            eventId = EventFactory.nextId(),
                            timestampMs = EventFactory.at(systemState.tick),
                            shipId = target.shipId,
                            systemId = systemState.systemId,
                            slotIndexes = listOf(slotIndex),
                            wearPerModule = pipeline.hullDamage,
                            tick = systemState.tick,
                        )
                    )
                }
            }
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

        return newState to queued
    }

    companion object {
        /**
         * Ближайший живой враг в радиусе — для автоперенаведения.
         *
         * Почему не в `rawShots`: там цель ещё жива и все в порядке.
         * Перенаводиться нужно **в моменте применения**, когда союзник
         * уже убил цель. Поэтому — отдельная функция.
         *
         * Ничья по расстоянию решается по `shipId`: иначе два одинаково
         * близких врага давали бы разный выбор при одинаковом состоянии,
         * и реплей разошёлся бы.
         */
        private fun findRetarget(
            state: SystemState,
            shot: Shot,
        ): org.oncraft.system.state.ShipInSpace? {
            val shooter = state.findShip(shot.shooterId) ?: return null
            // Дальность — та же, что была у оружия: не придумываем новую.
            val maxRange = shot.rangeForRetarget
            return state.ships.values
                .filter { it.ship.isAlive }
                .filter { it.faction != shooter.faction }
                .map { candidate ->
                    val dx = (candidate.positionFloat.first - shooter.positionFloat.first).toDouble()
                    val dy = (candidate.positionFloat.second - shooter.positionFloat.second).toDouble()
                    candidate to kotlin.math.sqrt(dx * dx + dy * dy)
                }
                .filter { (_, dist) -> dist <= maxRange }
                .minWithOrNull(
                    compareBy<Pair<org.oncraft.system.state.ShipInSpace, Double>> { it.second }
                        .thenBy { it.first.shipId },
                )
                ?.first
        }

        /**
         * Разобрать закодированный эффект `"BURN:2:3"` в [DamageOverTime].
         *
         * Битый или неполный формат — `null`, а не исключение: контент
         * с опечаткой не должен ронять бой, он должен просто не работать.
         */
        private fun parseDoT(encoded: String, sourceId: String, damageType: String): DamageOverTime? {
            val parts = encoded.split(':')
            if (parts.size != 3) return null
            val type = parts[0].trim()
            val dmg = parts[1].trim().toIntOrNull() ?: return null
            val ticks = parts[2].trim().toIntOrNull() ?: return null
            if (type.isEmpty() || dmg <= 0 || ticks <= 0) return null
            return DamageOverTime(
                type = type.uppercase(),
                damagePerTick = dmg,
                remainingTicks = ticks,
                sourceShipId = sourceId,
                damageType = damageType,
            )
        }

        /**
         * Окно разрешения по умолчанию, тиков.
         *
         * Совпадает с `CombatState.resolutionTicksTotal` при настройках
         * по умолчанию (`combatTickSeconds = 3.0`, `LOGIC_HZ = 30`).
         * Параметр нужен только для тестов и для случаев, когда бой
         * настроен иначе — вызывающая сторона обязана передать реальное
         * значение из состояния боя.
         */
        const val DEFAULT_RESOLUTION_TICKS: Int = 90
    }
}
