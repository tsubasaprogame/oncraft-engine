package org.oncraft.combat.model

import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.combat.model.ai.ReputationDebugLog
import org.oncraft.combat.model.ai.PursueConsideration
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.ReputationResolver
import kotlin.math.absoluteValue
import kotlin.random.Random

/**
 * NPC decision-making logic ("мозг").
 * Обновляет цели (NpcGoal) на основе роли и ситуации.
 * TD-78 Step 3.
 */
object NpcBehavior {
    /**
     * TD-79b: длительность посадки в тиках.
     * Посадка — «обязательство»: NPC стоит замиршим короткое время, затем убирается в ангар.
     * TD-85: уменьшено с 30 до 10 — за 10 тиков планета сдвигается меньше (орбита ~10-20 units/тик).
     */
    const val HANGAR_LANDING_TICKS: Long = 10L

    /**
     * Обновляет поведение NPC.
     * Вызывается периодически (throttled), обновляет NpcState в registry.
     * 
     * @param instanceId ID persistent instance (NPC)
     * @param shipId ID корабля NPC в SystemState
     * @param role Роль NPC (TRADER, PATROL, CIVILIAN, etc.)
     * @param registry Кэш состояний NPC
     * @param systemState Runtime состояние системы
     * @param systemMap Карта системы (планеты, станции)
     * @param tick Текущий тик
     * @param rng Seeded RNG (детерминизм)
     */
    fun update(
        instanceId: String,
        shipId: String,
        role: NpcRole,
        registry: InstanceRegistry,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random,
        isHostile: ((String?, String?) -> Boolean)? = null,
        reputationResolver: ReputationResolver? = null,
        /**
         * Навыки пилота из `EntityBlueprint.pilot.skills` ("piloting", "trading").
         *
         * Пусто — NPC без blueprint пилота, тогда все бонусы от навыков равны нулю
         * и поведение остаётся прежним. Источник — SystemSession через BlueprintRegistry.
         */
        pilotSkills: Map<String, Int> = emptyMap()
    ) {
        // 1. Get or initialize state (нужно ДО троттлинга — для goal-aware интервала).
        // TD-79b (фикс F1): проверка боя убрана отсюда — единственный источник правды
        // это SystemSession (combatState.plans). NpcBehavior не решает, идёт бой или нет.
        val state = registry.getState(instanceId) ?: NpcState(
            role = role,
            goal = NpcGoal.Idle
        ).also {
            registry.updateState(instanceId, it)
        }

        logReputationSnapshot(instanceId, registry, reputationResolver, tick)

        // 3. Throttling с jitter, goal-aware (TD-79b фикс A2):
        //    в TravelTo — раз в 5 тиков (быстрее замечаем прибытие),
        //    иначе — раз в 15.
        if (!shouldUpdate(instanceId, tick, state.goal)) return
        
        // 4. Decide next goal based on role and current state
        // TD-81: WaitAt (cooldown) — sticky goal, не перезаписывать до истечения
        //
        // ДЕФЕКТ 3 (2026-10-25): перед решением проверить, жива ли текущая цель.
        // Живой ShipInSpace продолжал лететь к трупу или удалённому объекту.
        val invalidated = invalidateDeadGoal(instanceId, state, registry, systemState, systemMap)
        val stateForDecision = invalidated ?: state
        val currentGoal = stateForDecision.goal
        val newGoal = if (currentGoal is NpcGoal.WaitAt && tick < currentGoal.untilTick) {
            // Cooldown не истёк — сохраняем WaitAt
            currentGoal
        } else {
            decideNextGoal(role, stateForDecision, shipId, registry, systemState, systemMap, tick, rng, isHostile, reputationResolver, pilotSkills)
        }

        // 4b. TD-81 (6.2): синхронизация isFleeing по выбранному goal (порт поведения decideTrader,
        //     где флаг мутировался внутри решения). Эквивалентно: в flee ⇔ goal == FleeFrom.
        val fleeSync = state.isFleeing != (newGoal is NpcGoal.FleeFrom)
        if (fleeSync) {
            registry.updateState(instanceId, state.copy(isFleeing = newGoal is NpcGoal.FleeFrom))
        }

        // 5. Update state if goal changed
        if (newGoal != state.goal) {
            // TD-86: acquire/release reservation (convergence fix).
            // Release: бросаем Pursue(X) → снимаем reservation с X, если он наш.
            // Acquire: начинаем Pursue(Y) → ставим reservation на Y.
            // Игрок-цель: getState вернёт null → пропускаем (инвариант, см. isReservedByOther).
            // Catch: oldGoal=Pursue, newGoal=WaitAt → release сработает здесь же, спец-код не нужен.
            val oldGoal = state.goal
            if (oldGoal is NpcGoal.Pursue) {
                val oldTargetId = oldGoal.shipId
                registry.getState(oldTargetId)
                    ?.takeIf { it.reservedBy == instanceId }
                    ?.let {
                        registry.updateState(
                            oldTargetId,
                            it.copy(reservedBy = null, reservationExpiresTick = null)
                        )
                    }
            }
            if (newGoal is NpcGoal.Pursue) {
                val newTargetId = newGoal.shipId
                registry.getState(newTargetId)?.let {
                    registry.updateState(
                        newTargetId,
                        it.copy(
                            reservedBy = instanceId,
                            reservationExpiresTick = tick + PursueConsideration.PURSUE_TIMEOUT
                        )
                    )
                }
            }
            // TD-78 Step 6 (фикс 4): берём СВЕЖЕЕ состояние из registry — decideTrader мог
            // обновить isFleeing (гистерезис). Используем stale local только для goal/phaseStartTick.
            val latest = registry.getState(instanceId) ?: state
            // TD-79b-anim: фиксируем старт фазы для alpha-анимации (Landing/Takeoff).
            val phaseStart = if (newGoal is NpcGoal.Landing || newGoal is NpcGoal.Takeoff) {
                tick
            } else {
                state.phaseStartTick
            }
            val updatedState = latest.copy(goal = newGoal, phaseStartTick = phaseStart)
            registry.updateState(instanceId, updatedState)
        }
    }
    
    /**
     * Сбрасывает goal, если его цель больше не существует — иначе NPC
     * «застревает»: летит к удалённому объекту или преследует мёртвый корабль
     * и никогда не выбирает новую цель.
     *
     * Возвращает обновлённый state (уже записанный в registry) либо null,
     * если goal валиден и менять нечего.
     *
     * `internal` — чтобы тесты могли позвать напрямую: при полном `update()`
     * `decideNextGoal` в том же тике перезаписывает goal, и след сброса теряется.
     *
     * | Goal | Валиден, если |
     * |---|---|
     * | Pursue/Escort(X) | X есть в системе и жив |
     * | TravelTo/DockAt/WaitAt/Landing(X) | объект X существует в карте |
     * | FleeFrom(_, X) | X == null или объект X существует |
     * | остальные | всегда валидны |
     *
     * Детерминизм: чистая проверка существования, без RNG и без времени.
     */
    internal fun invalidateDeadGoal(
        instanceId: String,
        state: NpcState,
        registry: InstanceRegistry,
        systemState: SystemState,
        systemMap: StarSystem,
    ): NpcState? {
        val goal = state.goal
        val lost = when (goal) {
            is NpcGoal.Pursue -> systemState.findShip(goal.shipId)?.ship?.isAlive != true
            is NpcGoal.Escort -> systemState.findShip(goal.shipId)?.ship?.isAlive != true
            is NpcGoal.TravelTo -> !objectExists(systemMap, goal.objectId)
            is NpcGoal.DockAt -> !objectExists(systemMap, goal.stationId)
            is NpcGoal.WaitAt -> !objectExists(systemMap, goal.objectId)
            is NpcGoal.Landing -> !objectExists(systemMap, goal.targetObjectId)
            is NpcGoal.FleeFrom -> {
                val tid = goal.targetObjectId
                tid != null && !objectExists(systemMap, tid)
            }
            else -> false
        }
        if (!lost) return null

        // Снимаем reservation с прежней цели — иначе она останется «занятой»
        // мёртвым преследователем и другие пираты её проигнорируют.
        if (goal is NpcGoal.Pursue) {
            registry.getState(goal.shipId)
                ?.takeIf { it.reservedBy == instanceId }
                ?.let {
                    registry.updateState(
                        goal.shipId,
                        it.copy(reservedBy = null, reservationExpiresTick = null),
                    )
                }
        }

        val cleared = state.copy(
            goal = NpcGoal.Idle,
            lastWaypointGoal = null,
            isFleeing = false,
        )
        registry.updateState(instanceId, cleared)
        return cleared
    }

    /** Существует ли объект карты (планета, луна, станция, jump point) с таким id. */
    internal fun objectExists(map: StarSystem, id: String): Boolean {
        if (map.findPlanet(id) != null) return true
        if (map.findStation(id) != null) return true
        if (map.jumpPoints.any { it.id == id || it.targetSystemId == id }) return true
        return map.planets.any { it.findMoon(id) != null }
    }

    /**
     * Throttling с jitter — со смещением по hash(instanceId).
     * TD-79b (фикс A2): goal-aware — в TravelTo чаще (5 тиков),
     * чтобы быстрее заметить прибытие (dist < 50) и перейти в DockAt.
     */
    private fun shouldUpdate(instanceId: String, tick: Long, goal: NpcGoal): Boolean {
        val offset = instanceId.hashCode().toLong().absoluteValue
        val interval = if (goal is NpcGoal.TravelTo) TRAVEL_THROTTLE_TICKS else DEFAULT_THROTTLE_TICKS
        return (tick + offset) % interval == 0L
    }

    private const val DEFAULT_THROTTLE_TICKS = 15L
    private const val TRAVEL_THROTTLE_TICKS = 5L

    /** Emits at most one stable-instance snapshot per 15-tick diagnostic window. */
    private fun logReputationSnapshot(
        instanceId: String,
        registry: InstanceRegistry,
        resolver: ReputationResolver?,
        tick: Long
    ) {
        if (!ReputationDebugLog.enabled() || resolver == null || tick % DEFAULT_THROTTLE_TICKS != 0L) return
        val ids = registry.alive().map { it.instanceId }.sorted()
        if (ids.isEmpty() || ids[(tick / DEFAULT_THROTTLE_TICKS % ids.size).toInt()] != instanceId) return
        val instance = registry.byId(instanceId) ?: return
        val snapshot = resolver.snapshotFor(instanceId, instance.factionId, instance.relations)
        val values = buildList {
            snapshot.factionReputation.forEach { (key, value) ->
                add("faction:$key=$value(${snapshot.factionSourceFor(key).debugLabel})")
            }
            snapshot.personalReputation.forEach { (key, value) ->
                add("personal:$key=$value(${snapshot.personalSourceFor(key).debugLabel})")
            }
        }.sortedWith(compareByDescending<String> { entry ->
            entry.substringAfter('=').substringBefore('(').toInt().absoluteValue
        }.thenBy { it }).take(3)
        ReputationDebugLog.log("[ReputationDebug] tick=$tick id=$instanceId snapshot=[${values.joinToString(", ")}]")
    }

    /**
     * TD-81 (6.5): параметры пиратского сканирования/flee переехали в
     * `FleeConsideration` / `PursueConsideration` (ai).
     */
    
    /**
     * Решает, какая цель должна быть у NPC на основе роли и текущего состояния.
     */
    private fun decideNextGoal(
        role: NpcRole,
        state: NpcState,
        shipId: String,
        registry: InstanceRegistry,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random,
        isHostile: ((String?, String?) -> Boolean)? = null,
        reputationResolver: ReputationResolver? = null,
        pilotSkills: Map<String, Int> = emptyMap()
    ): NpcGoal {
        // TD-81 (6.5): ВСЕ роли → Utility AI (единый код-путь).
        // ALLY/RANGER теперь тоже trader-like (веса черновые, реальное поведение — Шаг 7).
        val ship = systemState.findShip(shipId) ?: return NpcGoal.Idle
        val ctx = org.oncraft.combat.model.ai.NpcContext(
            self = org.oncraft.combat.model.ai.NpcSelf(ship = ship, state = state, role = role),
            system = systemMap,
            systemState = systemState,
            // Честность AI (аудит 2026-10-30): NPC не должен видеть корабли,
            // которые вне радиуса его сенсоров. Раньше здесь был весь список,
            // и бот «читал мысли»: видел пирата за краем экрана и за пределами
            // своего сканера.
            //
            // Радиус берётся из `visibilityRadius` (его дает локатор/сканер).
            // 0 — сенсоров нет: тогда видит только ближайшее окружение
            // (DEFAULT_SENSE_RADIUS), иначе без локатора NPC были бы слепы
            // и весь Utility AI выродился бы в Idle.
            nearby = systemState.aliveShips().filter { other ->
                other.shipId != shipId &&
                    org.oncraft.space.model.GridNavigator.distance(
                        ship.coordinates,
                        other.coordinates,
                    ) <= senseRadiusFor(ship)
            },
            tick = tick,
            currentGoal = state.goal,
            // Раньше hp/maxHp были null — considerations не видели, насколько NPC ранен.
            hp = ship.ship.hullHp,
            maxHp = ship.ship.maxHullHp,
            skills = pilotSkills,
            reputation = reputationResolver?.snapshotFor(
                actorId = shipId,
                factionId = registry.byId(shipId)?.factionId,
                relations = registry.byId(shipId)?.relations ?: emptyMap(),
            ) ?: org.oncraft.world.model.ReputationSnapshot.empty(),
            registry = registry,
            isHostile = isHostile,
            rng = rng
        )
        return org.oncraft.combat.model.ai.NpcBrain.decide(ctx)
    }

    /**
     * Радиус, в котором NPC обнаруживает другие корабли.
     *
     * `visibilityRadius` — стат локатора. Если его нет (0), берём
     * `DEFAULT_SENSE_RADIUS`: без этого NPC без локатора не видел бы
     * никого и Utility AI выродился бы в бесконечный `Idle`.
     */
    private fun senseRadiusFor(ship: org.oncraft.system.state.ShipInSpace): Int {
        val fromSensor = ship.ship.stats["visibilityRadius"] ?: 0
        return if (fromSensor > 0) fromSensor else DEFAULT_SENSE_RADIUS
    }

    /**
     * Радиус обнаружения, когда локатора нет.
     *
     * 150 — примерно треть типичной карты (500×500): NPC видит то,
     * что уже рядом и угрожает ему, но не сканирует всю систему.
     */
    const val DEFAULT_SENSE_RADIUS: Int = 150
}
