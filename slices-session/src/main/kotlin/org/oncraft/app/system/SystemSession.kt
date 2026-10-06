package org.oncraft.app.system

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result as OnCraftResult
import org.oncraft.combat.engine.CombatSession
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
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState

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

    var combatSession: CombatSession? = null
        private set

    /**
     * TD-63: фаза мира вне боя. Боем не управляет — см. CombatPhase.
     */
    var worldPhase: WorldPhase = WorldPhase.PLANNING
        private set

    /**
     * TD-63: тиков осталось в текущем ходу.
     */
    var worldTickRemaining: Int = 0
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

        // TD-20.0c.2.A: combat mode — тикаем CombatSession, не flightEngine.
        val combat = combatSession
        if (combat != null) {
            repeat(n) {
                if (combat.state.isResolving) {
                    val beforeResolving = combat.state.isResolving
                    when (combat.tick()) {
                        is OnCraftResult.Failure -> return@repeat
                        is OnCraftResult.Success -> {
                            replaceState(combat.state.systemState)
                            time = time.advance()
                            // c.2.6: 1 боевой ход = 1 час игрового времени.
                            // За такт уже прошло resolutionTicksTotal секунд, добавляем остаток часа.
                            if (beforeResolving && combat.state.isPlanning) {
                                val alreadyAdvanced = combat.state.resolutionTicksTotal.toLong()
                                val extra = (3600L - alreadyAdvanced).coerceAtLeast(0L)
                                time = time.advance(extra)
                            }
                        }
                    }
                }
            }
            return OnCraftResult.Success(state)
        }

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
        return OnCraftResult.Success(state)
    }

    override fun setTimeScale(scale: TimeScale) {
        time = time.withScale(scale)
    }

    /**
     * TD-63 §2: начать ход. PLANNING -> RESOLVING, tickRemaining = TURN_TICKS.
     * В бою — no-op: боем управляет CombatSession.
     */
    fun startTurn(): OnCraftResult<SystemState> {
        if (combatSession != null) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Cannot start turn during combat")
            )
        }
        if (worldPhase == WorldPhase.RESOLVING) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Turn already in progress")
            )
        }
        worldPhase = WorldPhase.RESOLVING
        worldTickRemaining = TURN_TICKS
        pauseAfterTurn = false
        return OnCraftResult.Success(state)
    }

    /**
     * TD-63 §3: отложенная пауза. В RESOLVING ход доигрывается до конца,
     * в PLANNING — просто остаёмся в PLANNING.
     */
    fun requestPauseAfterTurn() {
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
        if (combatSession != null) return false
        val phaseBefore = worldPhase
        val r = startTurn()
        return phaseBefore != worldPhase && r is OnCraftResult.Success
    }

    /**
     * TD-20.0c.2.A: debug entry. В будущем — триггер "урон по игроку".
     * MVP: playerId == shipId (см. CombatSession.applyWaypoints).
     */
    fun startCombat(enemyShipId: String): OnCraftResult<CombatState> {
        if (combatSession != null) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Combat already active")
            )
        }
        if (state.findShip(enemyShipId) == null) {
            return OnCraftResult.Failure(
                OnCraftError.EngineError("Enemy '$enemyShipId' not found")
            )
        }
        val initial = CombatState(systemState = state)
        val combat = CombatSession(
            systemId = map.id,
            map = map,
            initialState = initial,
            playerIds = setOf(playerShipId),
            weaponResolver = weaponResolver,
            aiProfileResolver = aiProfileResolver,
            isHostile = isHostile,
            eventBus = eventBus
        )
        when (val r = combat.startCombat()) {
            is OnCraftResult.Failure -> return r
            is OnCraftResult.Success -> { /* ok */ }
        }
        combatSession = combat
        return OnCraftResult.Success(combat.state)
    }

    fun endCombat(): OnCraftResult<CombatState> {
        val combat = combatSession
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("No active combat")
            )
        when (val r = combat.endCombat()) {
            is OnCraftResult.Failure -> return r
            is OnCraftResult.Success -> { /* ok */ }
        }
        replaceState(combat.state.systemState)
        combatSession = null
        return OnCraftResult.Success(combat.state)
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
     * Очистить автопилот.
     */
    fun clearAutopilot(): OnCraftResult<SystemState> {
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
