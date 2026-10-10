package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.DockReason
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
        val newGoal = decideNextGoal(role, state, shipId, systemState, systemMap, tick, rng)
        
        // 5. Update state if goal changed
        if (newGoal != state.goal) {
            // TD-79b-anim: фиксируем старт фазы для alpha-анимации (Landing/Takeoff).
            val phaseStart = if (newGoal is NpcGoal.Landing || newGoal is NpcGoal.Takeoff) {
                tick
            } else {
                state.phaseStartTick
            }
            val updatedState = state.copy(goal = newGoal, phaseStartTick = phaseStart)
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
    
    /**
     * Решает, какая цель должна быть у NPC на основе роли и текущего состояния.
     */
    private fun decideNextGoal(
        role: NpcRole,
        state: NpcState,
        shipId: String,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random
    ): NpcGoal {
        return when (role) {
            NpcRole.TRADER -> decideTrader(state, shipId, systemState, systemMap, tick, rng)
            NpcRole.PATROL -> decidePatrol(state, systemMap, rng)
            NpcRole.CIVILIAN -> decideCivilian(state, shipId, systemState, systemMap, tick, rng)
            NpcRole.PIRATE -> NpcGoal.Idle  // TODO: Step 6
            NpcRole.ALLY -> NpcGoal.Idle    // TODO: Step 7
            NpcRole.RANGER -> NpcGoal.Idle  // TODO: Step 7
        }
    }
    
    /**
     * TRADER: Idle → TravelTo (station) → DockAt → WaitAt (3-5 min) → TravelTo (new station).
     */
    private fun decideTrader(
        state: NpcState,
        shipId: String,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        rng: Random
    ): NpcGoal {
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

    private fun distanceToPoint(ship: ShipInSpace, x: Float, y: Float): Double {
        val dx = (x - ship.positionFloat.first).toDouble()
        val dy = (y - ship.positionFloat.second).toDouble()
        return sqrt(dx * dx + dy * dy)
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
