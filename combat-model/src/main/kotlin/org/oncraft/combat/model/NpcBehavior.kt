package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.DockReason
import org.oncraft.world.model.FactionRelations
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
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
     * Фикс L2: 30 тиков (1/3 хода) — визуально: долетел → пауза → исчез.
     */
    const val HANGAR_LANDING_TICKS: Long = 30L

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
        rng: Random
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

        // 3. Throttling с jitter, goal-aware (TD-79b фикс A2):
        //    в TravelTo — раз в 5 тиков (быстрее замечаем прибытие),
        //    иначе — раз в 15.
        if (!shouldUpdate(instanceId, tick, state.goal)) return
        
        // 4. Decide next goal based on role and current state
        val newGoal = decideNextGoal(role, state, shipId, registry, systemState, systemMap, tick, rng)

        // 4b. TD-81 (6.2): синхронизация isFleeing по выбранному goal (порт поведения decideTrader,
        //     где флаг мутировался внутри решения). Эквивалентно: в flee ⇔ goal == FleeFrom.
        val fleeSync = state.isFleeing != (newGoal is NpcGoal.FleeFrom)
        if (fleeSync) {
            registry.updateState(instanceId, state.copy(isFleeing = newGoal is NpcGoal.FleeFrom))
        }

        // 5. Update state if goal changed
        if (newGoal != state.goal) {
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

    // TD-78 Step 6 (MVP/заглушка): параметры пиратского сканирования.
    /** Радиус сканирования пирата (ищет жертву). */
    const val SCAN_RADIUS: Double = 300.0
    /** Радиус угрозы: торговец убегает, если пират ближе. */
    const val THREAT_RADIUS: Double = 200.0
    /** Тimeout погони: не догнал за столько тиков → новая цель. */
    const val PURSUE_TIMEOUT: Long = 300L
    /** Дистанция «поймал» — заглушка без урона. */
    const val CATCH_DISTANCE: Double = 50.0
    /** Радиус, в котором патруль/союзник считается сопровождением жертвы. */
    const val ESCORT_RADIUS: Double = 250.0
    /** TD-78 Step 6 (фикс 2): порог raidTendency — >= охотник, < мирный. */
    const val RAID_TENDENCY_THRESHOLD: Float = 0.5f
    /** TD-78 Step 6 (фикс 3): множитель SCAN_RADIUS для отмены погони. */
    const val PURSUE_ABORT_FACTOR: Double = 1.5
    /** TD-78 Step 6 (фикс 3): отступ от границы карты для отмены погони. */
    const val PURSUE_BOUNDS_MARGIN: Double = 50.0
    /** TD-78 Step 6 (фикс 4): множитель выхода из flee (гистерезис). */
    const val THREAT_EXIT_FACTOR: Double = 1.5
    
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
        rng: Random
    ): NpcGoal {
        // TD-81 (6.2/6.3/6.4): TRADER/CIVILIAN/PATROL/PIRATE → Utility AI. ALLY/RANGER — старая логика.
        if (role == NpcRole.TRADER || role == NpcRole.CIVILIAN ||
            role == NpcRole.PATROL || role == NpcRole.PIRATE
        ) {
            val ship = systemState.findShip(shipId)
            if (ship != null) {
                val ctx = org.oncraft.combat.model.ai.NpcContext(
                    self = org.oncraft.combat.model.ai.NpcSelf(ship = ship, state = state, role = role),
                    system = systemMap,
                    systemState = systemState,
                    nearby = systemState.aliveShips().filter { it.shipId != shipId },
                    tick = tick,
                    currentGoal = state.goal,
                    registry = registry,
                    rng = rng
                )
                return org.oncraft.combat.model.ai.NpcBrain.decide(ctx)
            }
        }
        return when (role) {
            NpcRole.TRADER -> decideTrader(registry, state, shipId, systemState, systemMap, tick, rng)
            NpcRole.PATROL -> decidePatrol(state, systemMap, rng)
            NpcRole.CIVILIAN -> decideCivilian(state, shipId, systemState, systemMap, tick, rng)
            NpcRole.PIRATE -> decidePirate(registry, state, shipId, systemState, systemMap, tick, rng)
            NpcRole.ALLY -> NpcGoal.Idle    // TODO: Step 7
            NpcRole.RANGER -> NpcGoal.Idle  // TODO: Step 7
        }
    }
    
    /**
     * TRADER: Idle → TravelTo (station) → DockAt → WaitAt (3-5 min) → TravelTo (new station).
     */
    private fun decideTrader(
        registry: InstanceRegistry,
        state: NpcState,
        shipId: String,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random
    ): NpcGoal {
        // TD-78 Step 6: защита от пирата — если враждебный пират-охотник ближе порога, убегаем.
        // TD-78 Step 6 (фикс 4): гистерезис — вход при dist < THREAT_RADIUS,
        // выход при dist > THREAT_RADIUS * THREAT_EXIT_FACTOR. Состояние в NpcState.isFleeing.
        // TODO: TD-XX surrender cargo/money (economy) if caught
        val fleeRadius = if (state.isFleeing) THREAT_RADIUS * THREAT_EXIT_FACTOR else THREAT_RADIUS
        val threat = nearestThreat(shipId, state, registry, systemState, tick, fleeRadius)
        if (threat != null) {
            // TD-78 Step 6 (регрессия 95a8fbd): цель побега — ближайший ангар.
            // Если уже долетели до ангара — садимся (DockAt → Landing → InHangar),
            // а не «висим» в FleeFrom вечно.
            val ship = systemState.findShip(shipId)
            val nearestHangar = if (ship != null) nearestHangarFor(ship, systemMap, tick) else null
            val distToHangar = if (ship != null && nearestHangar != null) {
                distanceToObject(ship, nearestHangar, systemMap, tick)
            } else null
            val speed = ship?.velocity?.magnitude?.coerceAtLeast(0.1) ?: 0.1
            val landingTriggerDist = (speed * HANGAR_LANDING_TICKS + 10.0).coerceAtLeast(50.0)
            if (nearestHangar != null && distToHangar != null && distToHangar < landingTriggerDist) {
                // Достигли укрытия — садимся. Остаёмся «в flee» до фактического InHangar.
                return NpcGoal.DockAt(nearestHangar, reason = DockReason.TRADE)
            }
            // Помечаем состояние «в flee» (гистерезис) и бежим к ближайшему ангару.
            registry.updateState(shipId, state.copy(isFleeing = true))
            return NpcGoal.FleeFrom(threat)
        }
        // Пират ушёл достаточно далеко / цель достигнута → выходим из flee.
        if (state.isFleeing) {
            registry.updateState(shipId, state.copy(isFleeing = false))
        }
        if (state.goal is NpcGoal.FleeFrom) {
            val ship = systemState.findShip(shipId) ?: return NpcGoal.Idle
            val target = tradeTargets(systemMap).randomOrNull(rng) ?: return NpcGoal.Idle
            val startDist = distanceToTarget(ship, target, systemMap, tick)
            return NpcGoal.TravelTo(target.id, initialDistance = startDist)
        }
        return when (val goal = state.goal) {
            is NpcGoal.Idle -> {
                // TD-79a: пул целей = станции + луны (луны — торговые точки, по moonId)
                val target = tradeTargets(systemMap).randomOrNull(rng) ?: return NpcGoal.Idle
                val startDist = systemState.findShip(shipId)?.let { ship ->
                    distanceToTarget(ship, target, systemMap, tick)
                }
                NpcGoal.TravelTo(target.id, initialDistance = startDist)
            }
            is NpcGoal.TravelTo -> {
                val ship = systemState.findShip(shipId) ?: return goal
                // Цель может быть станцией ИЛИ луной — разрешаем позицию универсально.
                val dist = distanceToObject(ship, goal.objectId, systemMap, tick) ?: return NpcGoal.Idle

                // TD-78 Step 7: фиксируем initialDistance, если ещё не зафиксирована.
                val initialDistance = goal.initialDistance
                if (initialDistance == null) {
                    return goal.copy(initialDistance = dist)
                }

                // TD-79a: приближение = просто dist < 50.0.
                // Для движущихся целей (луны/планеты) монотонность дистанции ненадёжна,
                // поэтому дельта больше не используется.
                //
                // TD-79b-anim: посадка триггерится РАНЬШЕ — чтобы за время Landing корабль
                // успел физически долететь до объекта. Порог = путь за LANDING_TICKS + margin.
                val speed = ship.velocity.magnitude.coerceAtLeast(0.1)
                val landingTriggerDist = (speed * HANGAR_LANDING_TICKS + 10.0).coerceAtLeast(50.0)
                if (dist < landingTriggerDist) {
                    NpcGoal.DockAt(goal.objectId, reason = DockReason.TRADE)
                } else {
                    goal  // keep traveling
                }
            }
            is NpcGoal.DockAt -> {
                // TD-79b: DockAt → Landing («обязательство на ход»).
                // Реальное удаление ShipInSpace и перевод в ангар делает SystemSession
                // по истечении untilTick (= tick + 90 = один ход).
                NpcGoal.Landing(goal.stationId, untilTick = tick + HANGAR_LANDING_TICKS)
            }
            // TD-79b: эти состояния полностью управляются SystemSession (не NpcBehavior).
            is NpcGoal.Landing -> goal
            is NpcGoal.WaitInHangar -> goal
            is NpcGoal.Takeoff -> goal
            is NpcGoal.WaitAt -> {
                if (tick >= goal.untilTick) {
                    // TD-79a: выбираем ДРУГУЮ цель из пула (не текущую).
                    val others = tradeTargets(systemMap).filter { it.id != goal.objectId }
                    val target = others.randomOrNull(rng)
                    if (target == null) {
                        // Других целей нет → продлить стоянку.
                        val waitTime = rng.nextInt(180, 301)
                        NpcGoal.WaitAt(goal.objectId, untilTick = tick + waitTime)
                    } else {
                        val startDist = systemState.findShip(shipId)?.let { ship ->
                            distanceToTarget(ship, target, systemMap, tick)
                        }
                        NpcGoal.TravelTo(target.id, initialDistance = startDist)
                    }
                } else {
                    goal  // keep waiting
                }
            }
            else -> NpcGoal.Idle  // fallback
        }
    }

    /**
     * TD-79a: торговая точка — ID цели (stationId или moonId).
     */
    private data class TradeTarget(val id: String)

    /**
     * TD-79b: пул торговых целей TRADER = все объекты с ангаром (SPACEPORT).
     * Включает станции, планеты со SPACEPORT и луны со SPACEPORT.
     * Исключает объекты без SPACEPORT.
     *
     * Продублировать логику hasHangar нельзя — используем StarSystem.hangarObjectIds().
     */
    private fun tradeTargets(systemMap: StarSystem): List<TradeTarget> =
        systemMap.hangarObjectIds().map { TradeTarget(it) }

    /**
     * TD-79a: дистанция от корабля до произвольной цели (станция / луна / планета).
     */
    private fun distanceToTarget(
        ship: ShipInSpace,
        target: TradeTarget,
        systemMap: StarSystem,
        tick: Long
    ): Double? = distanceToObject(ship, target.id, systemMap, tick)

    /**
     * TD-79a: дистанция от корабля до объекта (станция / луна / планета).
     * Возвращает null, если объект не найден.
     */
    private fun distanceToObject(
        ship: ShipInSpace,
        objectId: String,
        systemMap: StarSystem,
        tick: Long
    ): Double? {
        // Станция (статична)
        val station = systemMap.stations.find { it.stationId == objectId }
        if (station != null) {
            val (sx, sy) = station.positionAtFloat(tick)
            return distanceToPoint(ship, sx, sy)
        }
        // Планета
        val planet = systemMap.planets.find { it.id == objectId }
        if (planet != null) {
            val (px, py) = planet.positionAtFloat(tick)
            return distanceToPoint(ship, px, py)
        }
        // Луна (движется вокруг родителя)
        for (p in systemMap.planets) {
            val moon = p.moons.find { it.id == objectId }
            if (moon != null) {
                val (mx, my) = p.positionOfMoonFloat(moon, tick)
                return distanceToPoint(ship, mx, my)
            }
        }
        return null
    }

    /**
     * Ближайший объект с ангаром (станция/планета/луна с SPACEPORT).
     * Единый источник цели побега (согласован с NpcNavigator.waypointFlee).
     */
    private fun nearestHangarFor(ship: ShipInSpace, systemMap: StarSystem, tick: Long): String? =
        systemMap.hangarObjectIds()
            .mapNotNull { id ->
                val pos = systemMap.positionOf(id, tick) ?: return@mapNotNull null
                id to distanceToPoint(ship, pos.x.toFloat(), pos.y.toFloat())
            }
            .minByOrNull { (_, d) -> d }
            ?.first

    private fun distanceToPoint(ship: ShipInSpace, x: Float, y: Float): Double {
        val dx = (x - ship.positionFloat.first).toDouble()
        val dy = (y - ship.positionFloat.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * TD-78 Step 6 (фикс 3): корабль за пределами карты (с отступом margin).
     * Нужен, чтобы пират/торговец не улетали за границы системы (телепорт в центр).
     */
    private fun outsideBounds(ship: ShipInSpace, systemMap: StarSystem, margin: Double): Boolean {
        val (x, y) = ship.positionFloat
        return x < -margin || y < -margin ||
            x > systemMap.width + margin || y > systemMap.height + margin
    }

    /**
     * TD-78 Step 6 (MVP): ближайший пират-угроза в радиусе (для flee торговца).
     * Роль берём из registry (fallback — по controller).
     *
     * TD-78 Step 6 (фикс 4/5): учитывает
     *  - raidTendency пирата >= порога (мирный пират не пугает),
     *  - враждебность через [FactionRelations] (дружественный пират не пугает),
     *  - гистерезис: вход при dist < radius, выход при dist > radius * THREAT_EXIT_FACTOR.
     *
     * @param alreadyFleeing true — торговец уже в flee (используем расширенный порог выхода)
     */
    private fun nearestThreat(
        shipId: String,
        state: NpcState,
        registry: InstanceRegistry,
        systemState: SystemState,
        tick: Long,
        radius: Double
    ): String? {
        val ship = systemState.findShip(shipId) ?: return null
        val traderRole = state.role
        return systemState.aliveShips()
            .filter { other -> other.shipId != shipId }
            .filter { other -> roleOf(other, registry) == NpcRole.PIRATE }
            .filter { other ->
                // Фракционные отношения: только враждебный пират.
                val pirateState = registry.getState(other.shipId)
                val pirateRole = roleOf(other, registry)
                FactionRelations.isHostile(ship.faction, other.faction, traderRole, pirateRole) &&
                    (pirateState == null || pirateState.raidTendency >= RAID_TENDENCY_THRESHOLD)
            }
            .filter { other ->
                val d = distanceToPoint(ship, other.positionFloat.first, other.positionFloat.second)
                d < radius
            }
            .minByOrNull { other ->
                distanceToPoint(ship, other.positionFloat.first, other.positionFloat.second)
            }
            ?.shipId
    }

    /** Роль корабля по registry (fallback — по controller). */
    private fun roleOf(ship: ShipInSpace, registry: InstanceRegistry): NpcRole {
        return registry.getState(ship.shipId)?.role ?: NpcRole.fromControllerType(ship.controller)
    }

    /**
     * TD-78 Step 6 (MVP/заглушка): поведение пирата.
     * Летает как торговец, но ищет одинокого торговца в SCAN_RADIUS и преследует его.
     *
     * // TODO: TD-XX scan cargo (economy) → assess risk (combat) → demand surrender (diplomacy)
     */
    private fun decidePirate(
        registry: InstanceRegistry,
        state: NpcState,
        shipId: String,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random
    ): NpcGoal {
        val ship = systemState.findShip(shipId) ?: return state.goal

        // TD-78 Step 6 (фикс 2): raidTendency — мирная «агрессия» (охота за добычей),
        // ОТДЕЛЬНО от боевого AiProfile.aggression.
        //   < 0.5 — мирный пират: летает как TRADER, жертву не ищет.
        //   >= 0.5 — охотник: сканирует и преследует.
        // TODO: TD-80 reputation — унифицировать в reputation profile.
        val hunter = state.raidTendency >= RAID_TENDENCY_THRESHOLD

        // Уже преследуем — проверить, не потеряли ли цель / не догнали ли.
        val current = state.goal
        if (current is NpcGoal.Pursue) {
            // Мирный пират бросил охоту → возврат к торговому циклу.
            if (!hunter) {
                return decideTrader(registry, state, shipId, systemState, systemMap, tick, rng)
            }
            val victim = systemState.findShip(current.shipId)
            if (victim == null) return pickPirateTravelTarget(ship, systemMap, tick, rng)
            val d = distanceToPoint(ship, victim.positionFloat.first, victim.positionFloat.second)
            if (d < CATCH_DISTANCE) {
                // Заглушка: без урона, только лог.
                println("[PIRATE-$shipId] caught [${current.shipId}]")
                return NpcGoal.WaitAt("__pirate_wait__", untilTick = tick + 30)
            }
            // Цель убежала далеко / timeout погони / ушли за границы → новая цель.
            val tooFar = d > SCAN_RADIUS * PURSUE_ABORT_FACTOR
            val outOfBounds = outsideBounds(ship, systemMap, PURSUE_BOUNDS_MARGIN)
            if (tooFar || outOfBounds || tick >= current.untilTick) {
                // TD-78 Step 6 (фикс 3): не летим за карту — отмена погони.
                val next = if (outOfBounds) null else findLoneTrader(shipId, registry, systemState, tick)
                if (next == null) return pickPirateTravelTarget(ship, systemMap, tick, rng)
                return NpcGoal.Pursue(next, untilTick = tick + PURSUE_TIMEOUT)
            }
            return current  // продолжаем погоню
        }

        // Мирный пират — не ищет жертву.
        if (!hunter) {
            return decideTrader(registry, state, shipId, systemState, systemMap, tick, rng)
        }

        // Ищем одинокого торговца рядом.
        val prey = findLoneTrader(shipId, registry, systemState, tick)
        if (prey != null) {
            return NpcGoal.Pursue(prey, untilTick = tick + PURSUE_TIMEOUT)
        }

        // Иначе — как торговец (базовый цикл вылета/посадки).
        return decideTrader(registry, state, shipId, systemState, systemMap, tick, rng)
    }

    /** Случайная торговая точка для пирата (или Idle, если нет). */
    private fun pickPirateTravelTarget(
        ship: ShipInSpace,
        systemMap: StarSystem,
        tick: Long,
        rng: Random
    ): NpcGoal {
        val target = tradeTargets(systemMap).randomOrNull(rng) ?: return NpcGoal.Idle
        val startDist = distanceToTarget(ship, target, systemMap, tick)
        return NpcGoal.TravelTo(target.id, initialDistance = startDist)
    }

    /**
     * TD-78 Step 6 (MVP): найти одинокого торговца (TRADER без PATROL/ALLY рядом)
     * в радиусе SCAN_RADIUS. Возвращает shipId или null.
     */
    private fun findLoneTrader(
        pirateId: String,
        registry: InstanceRegistry,
        systemState: SystemState,
        tick: Long
    ): String? {
        val pirate = systemState.findShip(pirateId) ?: return null
        val pirateF = pirate.positionFloat
        val traders = systemState.aliveShips().filter { other ->
            other.shipId != pirateId && roleOf(other, registry) == NpcRole.TRADER
        }
        for (trader in traders) {
            val d = distanceToPoint(pirate, trader.positionFloat.first, trader.positionFloat.second)
            if (d > SCAN_RADIUS) continue
            if (isEscorted(trader, registry, systemState)) continue
            return trader.shipId
        }
        return null
    }

    /** Есть ли рядом с торговцем PATROL/ALLY (сопровождение). */
    private fun isEscorted(
        trader: ShipInSpace,
        registry: InstanceRegistry,
        systemState: SystemState
    ): Boolean {
        return systemState.aliveShips().any { other ->
            if (other.shipId == trader.shipId) return@any false
            val role = roleOf(other, registry)
            if (role != NpcRole.PATROL && role != NpcRole.ALLY) return@any false
            val d = distanceToPoint(
                trader,
                other.positionFloat.first,
                other.positionFloat.second
            )
            d < ESCORT_RADIUS
        }
    }
    
    /**
     * PATROL: Idle → Patrol (3-5 waypoints).
     */
    private fun decidePatrol(
        state: NpcState,
        systemMap: StarSystem,
        rng: Random
    ): NpcGoal {
        return when (state.goal) {
            is NpcGoal.Idle -> {
                // Generate 3-5 patrol waypoints around system center
                val count = rng.nextInt(3, 6)
                val waypoints = generatePatrolWaypoints(systemMap, count, rng)
                NpcGoal.Patrol(waypoints)
            }
            is NpcGoal.Patrol -> state.goal  // keep patrolling
            else -> NpcGoal.Idle  // fallback
        }
    }
    
    /**
     * Генерирует валидные waypoints для патруля.
     * Координаты не должны быть внутри планет/звёзд.
     */
    private fun generatePatrolWaypoints(
        systemMap: StarSystem,
        count: Int,
        rng: Random
    ): List<Coordinates> {
        val waypoints = mutableListOf<Coordinates>()
        val systemRadius = 1000  // safe radius around center
        
        repeat(count) {
            // Generate random point in circle around (0, 0)
            val angle = rng.nextDouble(0.0, 2 * PI)
            val radius = rng.nextDouble(200.0, systemRadius.toDouble())
            val x = (radius * cos(angle)).toInt()
            val y = (radius * sin(angle)).toInt()
            waypoints.add(Coordinates(x, y))
        }
        
        return waypoints
    }
    
    /**
     * CIVILIAN: Idle → TravelTo (planet) → WaitAt (10-15 min) → TravelTo (new planet).
     */
    private fun decideCivilian(
        state: NpcState,
        shipId: String,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random
    ): NpcGoal {
        return when (val goal = state.goal) {
            is NpcGoal.Idle -> {
                // TD-79a: пул целей CIVILIAN = планеты + луны
                val target = civilianTargets(systemMap).randomOrNull(rng) ?: return NpcGoal.Idle
                val startDist = systemState.findShip(shipId)?.let { ship ->
                    distanceToObject(ship, target.id, systemMap, tick)
                }
                NpcGoal.TravelTo(target.id, initialDistance = startDist)
            }
            is NpcGoal.TravelTo -> {
                // TD-79a: раньше был безусловный переход в WaitAt → NPC бросал путь,
                // не долетев. Теперь — только по достижении цели (как у TRADER).
                val ship = systemState.findShip(shipId) ?: return goal
                val dist = distanceToObject(ship, goal.objectId, systemMap, tick) ?: return NpcGoal.Idle

                val initialDistance = goal.initialDistance
                if (initialDistance == null) {
                    // Дистанция только что зафиксирована — решения о прибытии нет.
                    return goal.copy(initialDistance = dist)
                }

                // TD-79a: приближение = dist < 50.0 (без монотонности — цели движутся).
                if (dist < 50.0) {
                    // Долетел → ждём 10-15 минут (600-900 тиков)
                    val waitTime = rng.nextInt(600, 901)
                    NpcGoal.WaitAt(goal.objectId, untilTick = tick + waitTime)
                } else {
                    goal  // keep traveling
                }
            }
            is NpcGoal.WaitAt -> {
                if (tick >= goal.untilTick) {
                    // TD-79a: выбираем ДРУГУЮ цель (не текущую).
                    val others = civilianTargets(systemMap).filter { it.id != goal.objectId }
                    val target = others.randomOrNull(rng)
                    if (target == null) {
                        // Других целей нет → продлить стоянку.
                        val waitTime = rng.nextInt(600, 901)
                        NpcGoal.WaitAt(goal.objectId, untilTick = tick + waitTime)
                    } else {
                        val startDist = systemState.findShip(shipId)?.let { ship ->
                            distanceToObject(ship, target.id, systemMap, tick)
                        }
                        NpcGoal.TravelTo(target.id, initialDistance = startDist)
                    }
                } else {
                    goal  // keep waiting
                }
            }
            // TD-79b: эти состояния полностью управляются SystemSession (не NpcBehavior).
            is NpcGoal.Landing -> goal
            is NpcGoal.WaitInHangar -> goal
            is NpcGoal.Takeoff -> goal
            else -> NpcGoal.Idle  // fallback
        }
    }

    /**
     * TD-79a: пул целей CIVILIAN = планеты + луны.
     */
    private fun civilianTargets(systemMap: StarSystem): List<TradeTarget> =
        systemMap.planets.map { TradeTarget(it.id) } +
            systemMap.allMoons().map { TradeTarget(it.id) }
}
