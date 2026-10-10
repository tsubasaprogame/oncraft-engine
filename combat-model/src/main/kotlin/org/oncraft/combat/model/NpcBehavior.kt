package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.Planet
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
        // 1. Combat priority: if in combat, AIPilot controls ship — do nothing
        if (isInCombat(shipId, systemState)) return
        
        // 2. Throttling with jitter: update every 15 ticks, staggered by instanceId hash
        if (!shouldUpdate(instanceId, tick)) return
        
        // 3. Get or initialize state
        val state = registry.getState(instanceId) ?: NpcState(
            role = role,
            goal = NpcGoal.Idle
        ).also {
            registry.updateState(instanceId, it)
        }
        
        // 4. Decide next goal based on role and current state
        val newGoal = decideNextGoal(role, state, shipId, systemState, systemMap, tick, rng)
        
        // 5. Update state if goal changed
        if (newGoal != state.goal) {
            val updatedState = state.copy(goal = newGoal)
            registry.updateState(instanceId, updatedState)
        }
    }
    
    /**
     * Проверяет, находится ли корабль в бою.
     * Если да — AIPilot контролирует, NpcBehavior молчит.
     */
    private fun isInCombat(shipId: String, systemState: SystemState): Boolean {
        // Check if ship is in combat mode
        // Simple heuristic: if ship has enemies within 200 units
        val ship = systemState.findShip(shipId) ?: return false
        val enemies = systemState.aliveShips().filter { other ->
            other.shipId != shipId &&
            other.faction != ship.faction &&
            distance(ship.coordinates, other.coordinates) < 200
        }
        return enemies.isNotEmpty()
    }
    
    private fun distance(a: Coordinates, b: Coordinates): Double {
        val dx = (a.x - b.x).toDouble()
        val dy = (a.y - b.y).toDouble()
        return sqrt(dx * dx + dy * dy)
    }
    
    /**
     * Throttling с jitter — обновлять раз в 15 тиков, со смещением по hash(instanceId).
     * Предотвращает "thundering herd" (одновременное обновление всех NPC).
     */
    private fun shouldUpdate(instanceId: String, tick: Long): Boolean {
        val offset = instanceId.hashCode().toLong().absoluteValue
        return (tick + offset) % 15L == 0L
    }
    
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
                // Pick random station and travel there
                val station = systemMap.stations.randomOrNull(rng) ?: return NpcGoal.Idle
                // TD-78 Step 7: фиксируем начальную дистанцию при выдаче цели
                val startDist = systemState.findShip(shipId)?.let { ship ->
                    distance(ship.coordinates, station.coordinates)
                }
                NpcGoal.TravelTo(station.stationId, initialDistance = startDist)
            }
            is NpcGoal.TravelTo -> {
                // Check if reached station
                val ship = systemState.findShip(shipId) ?: return goal
                val station = systemMap.stations.find { it.stationId == goal.objectId } ?: return NpcGoal.Idle
                val dist = distance(ship.coordinates, station.coordinates)

                // TD-78 Step 7: фиксируем initialDistance, если ещё не зафиксирована
                // (цель могла быть загружена из save/или выдана до появления корабля).
                // После фиксации НЕ трогаем — иначе сломается проверка приближения.
                val initialDistance = goal.initialDistance
                if (initialDistance == null) {
                    val fixedGoal = goal.copy(initialDistance = dist)
                    // Дистанция только что зафиксирована — приближения ещё не было,
                    // в этом тике решение о докинге не принимаем.
                    return fixedGoal
                }

                // Переход в DockAt только если: близко И реально приблизился (> 5 units).
                // Защита: нулевая стартовая дистанция (уже на месте) сразу считается arrival.
                val approached = initialDistance < 5.0 || (initialDistance - dist) > 5.0

                if (dist < 50.0 && approached) {
                    NpcGoal.DockAt(goal.objectId, reason = DockReason.TRADE)
                } else {
                    goal  // keep traveling
                }
            }
            is NpcGoal.DockAt -> {
                // Docked → wait 3-5 minutes (180-300 ticks)
                val waitTime = rng.nextInt(180, 301)
                NpcGoal.WaitAt(goal.stationId, untilTick = tick + waitTime)
            }
            is NpcGoal.WaitAt -> {
                if (tick >= goal.untilTick) {
                    // TD-79a: выбираем ДРУГУЮ станцию (не текущую), иначе NPC получает
                    // TravelTo к станции, где уже стоит (dist≈0) → approached=false навсегда.
                    val otherStations = systemMap.stations.filter { it.stationId != goal.objectId }
                    val station = otherStations.randomOrNull(rng)
                    if (station == null) {
                        // Других станций нет → продлить стоянку, остаться у текущей.
                        val waitTime = rng.nextInt(180, 301)
                        NpcGoal.WaitAt(goal.objectId, untilTick = tick + waitTime)
                    } else {
                        // TD-78 Step 7: фиксируем начальную дистанцию при выдаче цели
                        val startDist = systemState.findShip(shipId)?.let { ship ->
                            distance(ship.coordinates, station.coordinates)
                        }
                        NpcGoal.TravelTo(station.stationId, initialDistance = startDist)
                    }
                } else {
                    goal  // keep waiting
                }
            }
            else -> NpcGoal.Idle  // fallback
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
                // Pick random planet
                val planet = systemMap.planets.randomOrNull(rng) ?: return NpcGoal.Idle
                // TD-79a: фиксируем начальную дистанцию при выдаче цели
                val startDist = systemState.findShip(shipId)?.let { ship ->
                    distanceToPlanet(ship, planet, tick)
                }
                NpcGoal.TravelTo(planet.id, initialDistance = startDist)
            }
            is NpcGoal.TravelTo -> {
                // TD-79a: раньше был безусловный переход в WaitAt → NPC бросал путь,
                // не долетев. Теперь — только по достижении цели (как у TRADER).
                val ship = systemState.findShip(shipId) ?: return goal
                val planet = systemMap.planets.find { it.id == goal.objectId } ?: return NpcGoal.Idle
                val dist = distanceToPlanet(ship, planet, tick)

                val initialDistance = goal.initialDistance
                if (initialDistance == null) {
                    // Дистанция только что зафиксирована — решения о прибытии нет.
                    return goal.copy(initialDistance = dist)
                }

                val approached = initialDistance < 5.0 || (initialDistance - dist) > 5.0
                if (dist < 50.0 && approached) {
                    // Долетел → ждём 10-15 минут (600-900 тиков)
                    val waitTime = rng.nextInt(600, 901)
                    NpcGoal.WaitAt(goal.objectId, untilTick = tick + waitTime)
                } else {
                    goal  // keep traveling
                }
            }
            is NpcGoal.WaitAt -> {
                if (tick >= goal.untilTick) {
                    // TD-79a: выбираем ДРУГУЮ планету (не текущую), иначе NPC
                    // получает TravelTo к планете, где уже стоит (dist≈0).
                    val otherPlanets = systemMap.planets.filter { it.id != goal.objectId }
                    val planet = otherPlanets.randomOrNull(rng)
                    if (planet == null) {
                        // Других планет нет → продлить стоянку.
                        val waitTime = rng.nextInt(600, 901)
                        NpcGoal.WaitAt(goal.objectId, untilTick = tick + waitTime)
                    } else {
                        val startDist = systemState.findShip(shipId)?.let { ship ->
                            distanceToPlanet(ship, planet, tick)
                        }
                        NpcGoal.TravelTo(planet.id, initialDistance = startDist)
                    }
                } else {
                    goal  // keep waiting
                }
            }
            else -> NpcGoal.Idle  // fallback
        }
    }

    /**
     * TD-79a: дистанция от корабля до планеты.
     * Планеты движутся (орбита) → позиция считается на текущий tick.
     */
    private fun distanceToPlanet(
        ship: ShipInSpace,
        planet: Planet,
        tick: Long
    ): Double {
        val (px, py) = planet.positionAtFloat(tick)
        val dx = (px - ship.positionFloat.first).toDouble()
        val dy = (py - ship.positionFloat.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }
}
