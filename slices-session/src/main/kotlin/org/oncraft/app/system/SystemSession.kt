package org.oncraft.app.system

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result as OnCraftResult
import org.oncraft.combat.engine.CombatEngine
import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.ship.model.ShipFactory
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import org.oncraft.tick.model.TimeScale
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcOverrides
import org.oncraft.world.model.NpcRole
import org.oncraft.combat.model.NpcBehavior
import org.oncraft.combat.model.NpcNavigator
import kotlin.random.Random

/**
 * Сессия полёта в системе.
 * Управляет SystemState + GameTime для одной системы.
 *
 * Пока для игрока одного. Позже — multiplayer.
 */
class SystemSession(
    override val map: StarSystem,
    val playerShipId: String,
    initialState: SystemState,
    var time: GameTime = GameTime(),
    val instanceRegistry: InstanceRegistry? = null,
    private val eventBus: org.oncraft.event.model.EventBus? = null
) : FlightSession {

    override val gameTime: GameTime get() = time

    override var state: SystemState = initialState
        private set

    private val flightEngine = FlightEngine()

    /**
     * TD-63 шаг 5: бой больше НЕ отдельная сессия — он часть этого цикла.
     * Состояние боя живёт прямо здесь, а его резолвер — [CombatEngine].
     *
     * null = бой не активен.
     */
    override var combatState: CombatState? = null
        private set

    /** TD-63 шаг 5: последние выстрелы боевого тика (для визуала). */
    private var lastCombatShots: List<org.oncraft.combat.model.Shot> = emptyList()

    /**
     * TD-63 шаг 5: бой активен. Замена старого `combatSession != null`.
     */
    override val inCombat: Boolean get() = combatState != null

    /** Резолвер боевого тика. Переиспользует FlightEngine. */
    private val combatEngine = CombatEngine(eventBus = eventBus)

    /**
     * TD-63: фаза мира вне боя. Боем не управляет — см. CombatPhase.
     */
    override var worldPhase: WorldPhase = WorldPhase.PLANNING
        private set

    /**
     * TD-63: тиков осталось в текущем ходу.
     */
    override var worldTickRemaining: Int = 0
        private set

    /**
     * TD-63 §3: пауза запрошена в RESOLVING — ход доигрывается до конца.
     */
    var pauseAfterTurn: Boolean = false
        private set

    /**
     * TD-20.1: резолвер оружия. Прокидывается из :app.
     * Default — NoOp (нет выстрелов), пока :app не установит настоящий.
     */
    var weaponResolver: org.oncraft.combat.model.WeaponResolver =
        org.oncraft.combat.model.NoOpWeaponResolver
     /**
     * TD-20.5: резолвер AI-профиля по id фракции.
     * Default — { null }, AI отключён. :app устанавливает рабочий резолвер.
     */
    var aiProfileResolver: (String?) -> org.oncraft.combat.model.AiProfile? = { null }

    /**
     * TD-20.5: проверка враждебности фракций. :app устанавливает из FactionRegistry.
     */
    var isHostile: (String?, String?) -> Boolean = { _, _ -> false }

    override fun playerShip(): ShipInSpace? = state.findShip(playerShipId)

    /**
     * Применить команду управления к игроку.
     */
    override fun applyCommand(command: ShipCommand): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val updated = flightEngine.applyCommand(ship, command, map)
        state = state.withShip(updated)
        return OnCraftResult.Success(state)
    }

    /**
     * Установить цель автопилота.
     */
    override fun setAutopilotTarget(target: Coordinates): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        state = state.withShip(
            ship.copy(
                targetCoordinates = target,
                targetObjectId = null,
                targetFloatX = target.x.toFloat(),
                targetFloatY = target.y.toFloat()
            )
        )
        return OnCraftResult.Success(state)
    }

    /**
     * Один tick. Автопилот для всех с targetCoordinates, потом tick().
     */
    override fun tick(n: Int): OnCraftResult<SystemState> {
        if (n <= 0) return OnCraftResult.Success(state)

        // TD-63 шаг 5: единый цикл. Бой больше НЕ отдельная ветка с ранним return —
        // он резолвится внутри общего repeat(n) ниже.
        // TD-20.5: NPC за пределами системы — уходят в transit через jump point.
        // Игрок никогда не уходит в transit этим путём.
        val marginX = map.width / 5
        val marginY = map.height / 5
        val outOfBounds = state.ships.values.filter { ship ->
            ship.shipId != playerShipId &&
            (ship.coordinates.x < -marginX || ship.coordinates.x > map.width + marginX ||
             ship.coordinates.y < -marginY || ship.coordinates.y > map.height + marginY)
        }
        if (outOfBounds.isNotEmpty()) {
            var s = state
            val jp = map.jumpPoints.randomOrNull()
            outOfBounds.forEach { ship ->
                if (jp != null && instanceRegistry != null) {
                    val existing = instanceRegistry.byId(ship.shipId)
                    if (existing != null) {
                        instanceRegistry.update(existing.copy(
                            location = InstanceLocation.InTransit(
                                fromSystemId = map.id,
                                toSystemId = jp.targetSystemId,
                                arrivalTick = state.tick + 900L
                            ),
                            state = InstanceState.FLED
                        ))
                        System.err.println("[System] ${ship.shipId} → transit to ${jp.targetSystemId}")
                    } else {
                        System.err.println("[System] ${ship.shipId} despawned (no instance)")
                    }
                } else {
                    System.err.println("[System] ${ship.shipId} despawned (no jump point)")
                }
                s = s.withoutShip(ship.shipId)
            }
            replaceState(s)
        }

        // TD-20.8e: NPC достиг jump point — уходит в transit.
        val atJump = state.ships.values.filter { ship ->
            ship.shipId != playerShipId &&
            map.jumpPoints.any { jp ->
                GridNavigator.distance(
                    ship.coordinates, jp.coordinates
                ) <= jp.radius.toDouble()
            }
        }
        if (atJump.isNotEmpty() && instanceRegistry != null) {
            var s = state
            atJump.forEach { ship ->
                val jp = map.jumpPoints.first { jp ->
                    GridNavigator.distance(
                        ship.coordinates, jp.coordinates
                    ) <= jp.radius.toDouble()
                }
                val existing = instanceRegistry.byId(ship.shipId)
                if (existing != null) {
                    instanceRegistry.update(existing.copy(
                        location = InstanceLocation.InTransit(
                            fromSystemId = map.id,
                            toSystemId = jp.targetSystemId,
                            arrivalTick = state.tick + 900L
                        ),
                        state = InstanceState.FLED
                    ))
                    System.err.println("[System] ${ship.shipId} escaped via jump point → ${jp.targetSystemId}")
                }
                s = s.withoutShip(ship.shipId)
            }
            replaceState(s)
        }

        repeat(n) {
            // TD-63: учёт хода. Один тик = один тик хода.
            if (worldPhase == WorldPhase.RESOLVING) {
                worldTickRemaining = (worldTickRemaining - 1).coerceAtLeast(0)
                if (worldTickRemaining == 0) {
                    // TD-63 §3: ход доигран до конца. Фаза всегда уходит в PLANNING
                    // (auto-pause). pauseAfterTurn НЕ сбрасываем здесь: он означает
                    // «игрок просил остановиться» и читается auto-continue, чтобы
                    // не запускать следующий ход автоматически.
                    worldPhase = WorldPhase.PLANNING
                }
            }

            // TD-63 шаг 5: бой — часть общего цикла. Резолвер сам двигает корабли.
            val cs = combatState
            if (cs != null && worldPhase == WorldPhase.RESOLVING) {
                val beforeResolving = cs.isResolving
                if (beforeResolving) {
                    val afterFire = if (cs.tickRemaining == cs.resolutionTicksTotal) {
                        val (fired, shots) = combatEngine.resolveFire(
                            systemState = state,
                            plans = cs.plans,
                            weaponResolver = weaponResolver,
                            map = map
                        )
                        lastCombatShots = shots
                        fired
                    } else {
                        state
                    }
                    val newTickRemaining = (cs.tickRemaining - 1).coerceAtLeast(0)
                    val newState = combatEngine.tick(afterFire, map)
                    var updated = cs.copy(
                        systemState = newState,
                        tickRemaining = newTickRemaining,
                        lastShots = lastCombatShots
                    )
                    for (s in lastCombatShots) {
                        updated = updated.withLastAttacker(s.targetId, s.shooterId)
                    }
                    // Переход RESOLVING -> PLANNING внутри боя: ход боя завершён.
                    if (newTickRemaining == 0) {
                        updated = updated.copy(
                            phase = CombatPhase.PLANNING,
                            turnNumber = cs.turnNumber + 1,
                            plans = cs.plans.mapValues { (_, p) -> p.cleared() },
                            lastShots = emptyList()
                        )
                        lastCombatShots = emptyList()
                        // TD-63: 1 боевой ход = 90 тиков = 1 час игрового времени.
                        // Дополнительного advance(extra) НЕ нужно — час набегает
                        // из advance() за каждый из 90 тиков (secondsPerTick = 40).
                    }
                    combatState = updated
                    replaceState(updated.systemState)
                    time = time.advance()
                    return@repeat
                }
            }

            // Retarget с lead pursuit: близко (< 5) — прямая цель, иначе — упреждение.
            val retargeted = state.ships.mapValues { (_, ship) ->
                val objectId = ship.targetObjectId ?: return@mapValues ship
                val currentPosF = resolveTargetFloat(objectId)
                    ?: return@mapValues ship.copy(
                        targetCoordinates = null,
                        targetObjectId = null,
                        targetFloatX = null,
                        targetFloatY = null
                    )

                // Расстояние до цели
                val dx = (currentPosF.first - ship.positionFloat.first).toDouble()
                val dy = (currentPosF.second - ship.positionFloat.second).toDouble()
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)

                // Близко (< 5) — прямая цель, без lead. Иначе — lead pursuit.
                val finalPosF = if (dist < 5.0) {
                    currentPosF
                } else {
                    val speed = ship.velocity.magnitude
                    leadPositionFloat(ship.positionFloat, speed, objectId) ?: currentPosF
                }

                ship.copy(
                    targetCoordinates = org.oncraft.entity.model.Coordinates(
                        finalPosF.first.toInt(),
                        finalPosF.second.toInt()
                    ),
                    targetFloatX = finalPosF.first,
                    targetFloatY = finalPosF.second
                )
            }
            state = state.copy(ships = retargeted)

            // TD-78 Step 5: NPC AI integration
            // Обновить поведение активных NPC (вне боя)
            // Важно: только в фазе RESOLVING, чтобы NPC не меняли мир во время планирования игрока
            if (instanceRegistry != null && worldPhase == WorldPhase.RESOLVING) {
                // Получить активные NPC инстансы в текущей системе
                val activeNpcs = instanceRegistry.all().filter { inst ->
                    inst.location is InstanceLocation.InSystem &&
                    (inst.location as InstanceLocation.InSystem).systemId == map.id &&
                    inst.state == InstanceState.ALIVE
                }

                // Обновить поведение каждого NPC
                activeNpcs.forEach { inst ->
                    val ship = state.findShip(inst.instanceId) ?: return@forEach

                    // Пропустить, если в бою (AIPilot управляет)
                    val inCombat = combatState?.plans?.containsKey(inst.instanceId) == true
                    if (inCombat) return@forEach

                    // Получить состояние NPC или определить роль из controller
                    val npcState = instanceRegistry.getState(inst.instanceId)
                    val role = npcState?.role ?: NpcRole.fromControllerType(ship.controller)

                    // Обновить цель через NpcBehavior
                    NpcBehavior.update(
                        instanceId = inst.instanceId,
                        shipId = inst.instanceId,
                        role = role,
                        registry = instanceRegistry,
                        systemState = state,
                        systemMap = map,
                        tick = state.tick,
                        rng = Random(map.id.hashCode().toLong() + state.tick)
                    )

                    // Получить обновлённое состояние и waypoint
                    val updatedState = instanceRegistry.getState(inst.instanceId) ?: return@forEach
                    val waypoint = NpcNavigator.waypointFor(
                        goal = updatedState.goal,
                        currentPosition = ship.coordinates,
                        systemState = state,
                        systemMap = map,
                        tick = state.tick
                    )

                    // Установить цель автопилота
                    if (waypoint != null) {
                        val updatedShip = ship.copy(
                            targetCoordinates = waypoint,
                            targetFloatX = waypoint.x.toFloat(),
                            targetFloatY = waypoint.y.toFloat(),
                            targetObjectId = null  // очистить object target
                        )
                        state = state.copy(ships = state.ships + (ship.shipId to updatedShip))
                    }
                }
            }

            // Автопилот для всех кораблей с целью
            val updatedShips = state.ships.mapValues { (_, ship) ->
                if (ship.targetCoordinates != null) {
                    flightEngine.autopilotTick(ship, map)
                } else ship
            }
            state = state.copy(ships = updatedShips)

            // Общий tick (движение по velocity)
            state = flightEngine.tick(state, map)
            time = time.advance()
        }

        // TD-78 Step 5: Flush dirty NPC states after turn
        instanceRegistry?.flushDirty()

        return OnCraftResult.Success(state)
    }

    override fun setTimeScale(scale: TimeScale) {
        time = time.withScale(scale)
    }

    /**
     * TD-63 §2: начать ход. PLANNING -> RESOLVING, tickRemaining = TURN_TICKS.
     * TD-63 шаг 5: работает и в бою, и вне боя — единый цикл.
     */
    override fun startTurn(): OnCraftResult<SystemState> {
        if (worldPhase == WorldPhase.RESOLVING) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Turn already in progress")
            )
        }
        worldPhase = WorldPhase.RESOLVING
        worldTickRemaining = TURN_TICKS
        pauseAfterTurn = false
        // TD-63 шаг 5: синхронизировать фазу боя с фазой мира.
        val cs = combatState
        if (cs != null) {
            prepareCombatTurn(cs)
        }
        return OnCraftResult.Success(state)
    }

    /**
     * TD-63 шаг 5: подготовка боевого хода — планы NPC + перенос waypoint'ов
     * в состояние кораблей, затем фаза RESOLVING.
     */
    private fun prepareCombatTurn(cs: CombatState) {
        var plans = cs.plans
        for (ship in state.ships.values) {
            if (ship.shipId == playerShipId) continue
            if (!ship.isAlive) continue
            val profile = aiProfileResolver(ship.faction) ?: continue
            val aiPlan = org.oncraft.combat.model.AIPilot.fillPlan(
                state = state,
                shipId = ship.shipId,
                profile = profile,
                playerIds = setOf(playerShipId),
                weaponResolver = weaponResolver,
                isHostile = isHostile,
                width = map.width,
                height = map.height,
                lastAttackers = cs.lastAttackers,
                jumpPoints = map.jumpPoints
            )
            if (aiPlan != null) plans = plans + (aiPlan.playerId to aiPlan)
        }
        var withTargets = state
        for ((planOwnerId, plan) in plans) {
            val objId = plan.waypointObjectId
            val waypoint = if (objId != null) {
                resolveTarget(objId) ?: plan.firstWaypoint
            } else {
                plan.firstWaypoint ?: continue
            } ?: continue
            val ship = withTargets.findShip(planOwnerId) ?: continue
            withTargets = if (objId != null) {
                withTargets.withShip(ship.withTargetObject(waypoint, objId))
            } else {
                withTargets.withShip(ship.withTarget(waypoint))
            }
        }
        replaceState(withTargets)
        combatState = cs.copy(
            systemState = withTargets,
            phase = CombatPhase.RESOLVING,
            tickRemaining = cs.resolutionTicksTotal,
            plans = plans
        )
    }

    /** TD-63 шаг 5: поставить waypoint игроку. Работает и в бою, и вне боя. */
    override fun combatSetWaypoint(coords: Coordinates): OnCraftResult<CombatState> {
        val cs = combatState ?: run {
            // Вне боя — обычный автопилот, чтобы флажок ставился всегда.
            setAutopilotTarget(coords)
            return OnCraftResult.Failure(
                OnCraftError.EngineError("No active combat")
            )
        }
        if (!cs.isPlanning) return OnCraftResult.Failure(
            OnCraftError.EngineError("Cannot set waypoint in phase=${cs.phase}")
        )
        val plan = cs.planFor(playerShipId).withWaypoint(coords)
        combatState = cs.withPlan(plan)
        return OnCraftResult.Success(combatState!!)
    }

    /** TD-63 шаг 5: waypoint с привязкой к объекту (планета/луна). */
    override fun combatSetWaypointObject(objectId: String, coords: Coordinates): OnCraftResult<CombatState> {
        val cs = combatState ?: run {
            // Вне боя — автопилот по id объекта (с упреждением).
            setAutopilotTargetById(objectId)
            return OnCraftResult.Failure(
                OnCraftError.EngineError("No active combat")
            )
        }
        if (!cs.isPlanning) return OnCraftResult.Failure(
            OnCraftError.EngineError("Cannot set waypoint in phase=${cs.phase}")
        )
        val plan = cs.planFor(playerShipId).withWaypointObject(objectId, coords)
        combatState = cs.withPlan(plan)
        return OnCraftResult.Success(combatState!!)
    }

    /** TD-63 шаг 5: выбрать цель в бою. null — снять. */
    override fun combatSetTarget(targetShipId: String?): OnCraftResult<CombatState> {
        val cs = combatState ?: return OnCraftResult.Failure(
            OnCraftError.EngineError("No active combat")
        )
        if (!cs.isPlanning) return OnCraftResult.Failure(
            OnCraftError.EngineError("Cannot set target in phase=${cs.phase}")
        )
        if (targetShipId != null && state.findShip(targetShipId) == null) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Target ship not found: $targetShipId")
            )
        }
        val plan = cs.planFor(playerShipId).withTarget(targetShipId)
        combatState = cs.withPlan(plan)
        return OnCraftResult.Success(combatState!!)
    }

    /**
     * TD-63 §3: отложенная пауза. В RESOLVING ход доигрывается до конца,
     * в PLANNING — просто остаёмся в PLANNING.
     */
    override fun requestPauseAfterTurn() {
        if (worldPhase == WorldPhase.RESOLVING) {
            pauseAfterTurn = true
        }
    }

    /**
     * TD-63 §8: auto-continue. Запускает следующий ход, если игрок
     * не просил паузу. Возвращает true, если ход запущен.
     */
    fun tryAutoContinueTurn(): Boolean {
        if (worldPhase != WorldPhase.PLANNING) return false
        if (pauseAfterTurn) return false
        val phaseBefore = worldPhase
        val r = startTurn()
        return phaseBefore != worldPhase && r is OnCraftResult.Success
    }

    /**
     * TD-63 шаг 5: вход в бой. Больше НЕ создаёт отдельную сессию —
     * помечает бой активным внутри этого цикла.
     */
    override fun startCombat(enemyShipId: String): OnCraftResult<CombatState> {
        if (combatState != null) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Combat already active")
            )
        }
        if (state.findShip(enemyShipId) == null) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Enemy '$enemyShipId' not found")
            )
        }
        val initial = CombatState(
            systemState = state,
            phase = CombatPhase.PLANNING
        )
        combatState = initial
        worldPhase = WorldPhase.PLANNING
        return OnCraftResult.Success(initial)
    }

    /** TD-63 шаг 5: выйти из боя. Ход боя не прерываем посередине. */
    override fun endCombat(): OnCraftResult<CombatState> {
        val cs = combatState
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("No active combat")
            )
        if (worldPhase == WorldPhase.RESOLVING) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Cannot end combat during resolution")
            )
        }
        val cleared = cs.copy(
            phase = CombatPhase.IDLE,
            tickRemaining = 0,
            plans = cs.plans.mapValues { (_, p) -> p.cleared() }
        )
        combatState = null
        lastCombatShots = emptyList()
        replaceState(cleared.systemState)
        return OnCraftResult.Success(cleared)
    }

    override fun replaceState(newState: SystemState) {
        state = newState
    }

    private fun resolveTarget(targetId: String, tick: Long = state.tick): Coordinates? {
        map.findPlanet(targetId)?.let { return it.positionAt(tick) }
        // Find moon by searching through all planets
        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                return planet.positionOfMoon(moon, tick)
            }
        }
        map.findStation(targetId)?.let { return it.positionAt(tick) }
        map.jumpPoints.find { it.targetSystemId == targetId || it.id == targetId }
            ?.let { return it.coordinates }
        return null
    }

    private fun resolveTargetFloat(targetId: String, tick: Long = state.tick): Pair<Float, Float>? {
        map.findPlanet(targetId)?.let { return it.positionAtFloat(tick) }
        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                return planet.positionOfMoonFloat(moon, tick)
            }
        }
        map.findStation(targetId)?.let {
            return it.positionAtFloat(tick)
        }
        map.jumpPoints.find { it.targetSystemId == targetId || it.id == targetId }
            ?.let { return Pair(it.coordinates.x.toFloat(), it.coordinates.y.toFloat()) }
        return null
    }

    /**
     * Упреждение траектории цели.
     * Итеративно: если цель движется, к моменту прибытия она будет в другой точке.
     * dist / speed = время (тиков). Точка обновляется 4 раза — сходится.
     */
    private fun leadPosition(ship: ShipInSpace, targetId: String): Coordinates? {
        var targetPos = resolveTarget(targetId) ?: return null
        val speed = ship.velocity.magnitude.coerceAtLeast(0.5)
        repeat(4) {
            val dist = GridNavigator.distance(ship.coordinates, targetPos)
            val ticksToHit = (dist / speed).toLong()
            val next = resolveTarget(targetId, state.tick + ticksToHit) ?: return targetPos
            targetPos = next
        }
        return targetPos
    }

    /**
     * Float версия lead pursuit. Итеративно уточняет точку встречи.
     * @param shipF текущая Float-позиция корабля
     * @param shipSpeed текущая скорость корабля (units/tick)
     * @param targetId id объекта (планета/луна/станция)
     * @return Float-координаты упреждающей точки или null
     */
    private fun leadPositionFloat(
        shipF: Pair<Float, Float>,
        shipSpeed: Double,
        targetId: String
    ): Pair<Float, Float>? {
        var targetPos = resolveTargetFloat(targetId) ?: return null
        val speed = shipSpeed.coerceAtLeast(0.5)
        repeat(4) {
            val dx = (targetPos.first - shipF.first).toDouble()
            val dy = (targetPos.second - shipF.second).toDouble()
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            val ticksToHit = (dist / speed).toLong()
            val next = resolveTargetFloat(targetId, state.tick + ticksToHit) ?: return targetPos
            targetPos = next
        }
        return targetPos
    }

    override fun setAutopilotTargetById(targetId: String): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val coords = resolveTarget(targetId)
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Target not found: $targetId")
            )
        val coordsF = resolveTargetFloat(targetId)
            ?: Pair(coords.x.toFloat(), coords.y.toFloat())
        state = state.withShip(
            ship.copy(
                targetCoordinates = coords,
                targetObjectId = targetId,
                targetFloatX = coordsF.first,
                targetFloatY = coordsF.second
            )
        )
        return OnCraftResult.Success(state)
    }

    /**
     * Посадить на планету или луну, если рядом.
     */
    override fun canLand(targetId: String): Boolean {
        val ship = playerShip() ?: return false
        val tick = state.tick

        // c.2.7: порог посадки = визуальный радиус на экране.
        // Планеты рендерятся как radius * 0.52 (см. SystemMapView).
        // Луны рендерятся как radius * 1.2.
        map.findPlanet(targetId)?.let { planet ->
            val pos = planet.positionAt(tick)
            val visualRadius = (planet.radius * 0.52f + 2f).coerceAtLeast(8f)
            return GridNavigator.distance(ship.coordinates, pos) <= visualRadius
        }

        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                val moonPos = planet.positionOfMoon(moon, tick)
                val visualRadius = (moon.radius * 1.2f + 2f).coerceAtLeast(5f)
                return GridNavigator.distance(ship.coordinates, moonPos) <= visualRadius
            }
        }

        return false
    }

    /**
     * Очистить автопилот. TD-66: доступно через FlightSession.
     */
    override fun clearAutopilot(): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        state = state.withShip(ship.copy(
            targetCoordinates = null,
            targetObjectId = null,
            targetFloatX = null,
            targetFloatY = null
        ))
        return OnCraftResult.Success(state)
    }

    /**
     * Переместить ship на позицию планеты/луны (после land).
     * Чтобы при takeoff ship стартовал от планеты, не от старой точки.
     */
    fun teleportPlayerTo(targetId: String): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val coords = resolveTarget(targetId)
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Target not found: $targetId")
            )
        state = state.withShip(ship.copy(
            coordinates = coords,
            velocity = Velocity.ZERO,
            targetCoordinates = null,
            targetObjectId = null
        ))
        return OnCraftResult.Success(state)
    }

    companion object {
        /** TD-63 §2: длина хода в тиках (3 сек при LOGIC_HZ=30). */
        const val TURN_TICKS: Int = 90

        /**
         * Создать начальную сессию для системы.
         * Игрок появляется у jump point.
         */
        fun start(
            map: StarSystem,
            playerShip: org.oncraft.ship.model.ShipInstance,
            extraShips: List<ShipInSpace> = emptyList(),
            eventBus: org.oncraft.event.model.EventBus? = null
        ): SystemSession {
            val startCoords = map.jumpPoints.firstOrNull()?.coordinates
                ?: Coordinates(map.width / 2, map.height / 2)

            val shipInSpace = ShipInSpace(
                shipId = playerShip.id,
                ship = playerShip,
                coordinates = startCoords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.PLAYER_MANUAL,
                faction = "player"
            )

            val shipsMap = buildMap {
                put(playerShip.id, shipInSpace)
                extraShips.forEach { put(it.shipId, it) }
            }

            val systemState = SystemState(
                systemId = map.id,
                ships = shipsMap,
                tick = 0,
                paused = true
            )

            return SystemSession(map, playerShip.id, systemState, eventBus = eventBus)
        }
    }
}
