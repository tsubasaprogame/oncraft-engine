package org.oncraft.app.system

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result as OnCraftResult
import org.oncraft.combat.engine.CombatEngine
import org.oncraft.combat.engine.CombatTickTask
import org.oncraft.combat.engine.DamageOverTimeTask
import org.oncraft.combat.engine.RepairDroidTask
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
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.ReputationResolver
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcOverrides
import org.oncraft.world.model.NpcRole
import org.oncraft.combat.model.NpcBehavior
import org.oncraft.combat.model.NpcNavigator
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.LootPickedUpEvent
import org.oncraft.system.state.LootDrop
import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.model.CommandKind
import org.oncraft.tick.model.TickScheduler
import kotlin.random.Random

/**
 * Сессия полёта в системе.
 * Управляет SystemState + GameTime для одной системы.
 *
 * Пока для игрока одного. Позже — multiplayer.
 */
class SystemSession(
    override val map: StarSystem,
    override val playerShipId: String,
    initialState: SystemState,
    var time: GameTime = GameTime(),
    override val instanceRegistry: InstanceRegistry? = null,
    private val eventBus: org.oncraft.event.model.EventBus? = null,
    private val reputationResolver: ReputationResolver? = null,
    private val lootRoller: LootRoller = LootRoller(),
    private val blueprintRegistry: BlueprintRegistry = BlueprintRegistry(),
    /**
     * Спонер для материализации прибывших NPC.
     *
     * `populate()` вызывается только при создании сессии — если система
     * уже в кеше, NPC из transit не появлялся никогда. Сессия сама зовёт
     * `materializeOne` раз за ход; без ссылки это невозможно.
     * null — сессия без спонера (тесты и восстановление).
     */
    private val systemSpawner: SystemSpawner? = null,
    /**
     * Кэш навыков пилотов по `blueprintId`.
     *
     * `BlueprintRegistry.all()` — линейный поиск, а `NpcBehavior.update`
     * вызывается на каждом тике решения для каждого NPC. Без кэша
     * это был бы O(n²) по числу кораблей в системе.
     */
    private val pilotSkillsCache: MutableMap<String, Map<String, Int>> = mutableMapOf(),
    /**
     * TD-230: лог команд для реплея.
     *
     * По умолчанию — свой экземпляр: сессия всегда готова к записи. Внешний
     * лог передаётся в тестах и при восстановлении, чтобы продолжить историю,
     * а не начать её заново.
     */
    val commandLog: CommandLog = CommandLog(),
    private val moduleDurability: (String) -> Int? = { null },
    dynamicBodyDefinitions: List<org.oncraft.physics.BodyDef> = emptyList(),
    physicsEventSink: (SystemPhysicsEvent) -> Unit = {},
) : FlightSession {

    /**
     * Записать команду в лог.
     *
     * Тик берётся **до** мутации состояния: при реплее сначала докручиваем
     * до этого тика, потом применяем. Ошибка здесь сдвинула бы всю реконструкцию
     * на один такт — поэтому вызов идёт первой строкой мутирующего метода.
     *
     * Исключений не бросает: лог — не повод для падения боя.
     */
    private fun logCommand(kind: CommandKind, payload: String = "{}") {
        try {
            commandLog.append(
                tick = state.tick,
                playerId = playerShipId,
                kind = kind,
                payload = payload,
            )
        } catch (e: Exception) {
            // Не роняем игру из-за лога: сбой записи — это потеря реплея,
            // а не потеря сессии. Факт фиксируется счётчиком, не консолью.
            logCommandFailures++
        }
    }

    /** Сколько раз запись в лог не удалась. Для тестов и диагностики. */
    var logCommandFailures: Long = 0L
        private set

    override val gameTime: GameTime get() = time

    /**
     * Приёмник сообщений о перемещении NPC через границу/прыжок.
     *
     * Снаружи меняется только через [setTransferNoticeSink], чтобы контракт
     * не раскрывал мутабельное поле и не позволял читать чужую подписку.
     */
    private var transferNoticeSink: ((shipId: String, destination: String?, tick: Long) -> Unit)? = null

    override fun setTransferNoticeSink(
        sink: ((shipId: String, destination: String?, tick: Long) -> Unit)?,
    ) {
        transferNoticeSink = sink
    }

    override var state: SystemState = initialState
        private set

    private val flightEngine = FlightEngine()

    private val asteroidBodyDefinitions = map.asteroidFields.sortedBy { it.id }
        .flatMap { AsteroidPhysicsRecipe.bodiesFor(it) }
        .associateBy { it.entityId }
    private val asteroidFragmentRecipes = asteroidBodyDefinitions.values
        .map { AsteroidPhysicsRecipe.fragmentsFor(it) }
        .associateBy { it.sourceEntityId }

    val physics = SystemPhysicsAdapter(
        map = map,
        initialState = state,
        dynamicBodyDefinitions = dynamicBodyDefinitions,
        fragmentRecipes = asteroidFragmentRecipes.values.toList(),
        eventSink = physicsEventSink,
    )

    init {
        val snapshot = physics.snapshot()
        if (snapshot != state.physics) {
            state = state.copy(physics = snapshot)
        }
    }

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
    private val combatEngine = CombatEngine(
        eventBus = eventBus,
        confirmedHitSink = physics::applyWeaponHit,
    )

    /**
     * TD-88: Scheduler — единая точка входа для периодических задач.
     *
     * CombatTickTask (priority=10): flight engine tick + autopilot + retarget.
     *   isActive = (combatState?.phase == RESOLVING)
     * RepairDroidTask (priority=20): hull regen via repairRate stat.
     *   interval = 90 ticks (resolutionTicksTotal, once per combat turn)
     *
     * Порядок: combat (10) → repair_droid (20) → damage_over_time (30).
     * Combat двигает корабли, repair чинит ПОСЛЕ — это важно для баланса.
     * DoT — последним: он применяется к итогу хода, а не к кораблю,
     * который этот ход ещё не отлетал.
     */
    private val scheduler = TickScheduler().apply {
        register(
            CombatTickTask(
                combatEngine = this@SystemSession.combatEngine,
                getCombatState = { this@SystemSession.combatState },
                getMap = { this@SystemSession.map },
            )
        )
        register(RepairDroidTask(intervalTicksParam = 90))
        // TD-108b: длительные эффекты (горит/кровоточит). Приоритет 30 —
        // после боя и регенерации, чтобы DoT видел итог хода.
        register(DamageOverTimeTask(intervalTicksParam = 90, eventBus = eventBus))
    }

    /** TD-22c: отслеживаем живые корабли для детекта убийств. */
    private var lastAliveShipIds: Set<String> = emptySet()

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

    /**
     * TD-79b: воссоздание ShipInSpace из PersistentInstance при вылете из ангара.
     * :app устанавливает рабочую реализацию (через BlueprintSpawner).
     * Default — null (вылет невозможен), NPC останется в ангаре.
     */
    var npcShipFactory: ((org.oncraft.world.model.PersistentInstance, org.oncraft.entity.model.Coordinates) -> ShipInSpace?)? = null

    override fun playerShip(): ShipInSpace? = state.findShip(playerShipId)

    /**
     * Применить команду управления к игроку.
     */
    override fun applyCommand(command: ShipCommand): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        // TD-230: запись ДО мутации — тик состояния до применения.
        logCommand(CommandKind.SHIP_COMMAND, CommandPayload.encode(command))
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
        logCommand(CommandKind.AUTOPILOT_TARGET, CommandPayload.encode(target))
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
            // Раньше здесь был `map.jumpPoints.randomOrNull()` — вылет за карту
            // телепортировал NPC в **случайную** соседнюю систему, игнорируя
            // выбранную цель `JumpTo`. Теперь прыжок только через реальные
            // jump point'ы (обрабатывается ниже в `atJump`), а вылет за карту
            // без цели — деспавн: корабль покинул зону симуляции.
            var s = state
            outOfBounds.forEach { ship ->
                val existing = instanceRegistry?.byId(ship.shipId)
                val goal = existing?.let { instanceRegistry?.getState(it.instanceId)?.goal }
                if (existing != null && goal is NpcGoal.JumpTo) {
                    instanceRegistry.update(existing.copy(
                        location = InstanceLocation.InTransit(
                            fromSystemId = map.id,
                            toSystemId = goal.targetSystemId,
                            arrivalTick = state.tick + NPC_TRANSIT_TICKS
                        ),
                        state = InstanceState.FLED
                    ))
                    System.err.println("[System] ${ship.shipId} → transit(goal) to ${goal.targetSystemId}")
                    transferNoticeSink?.invoke(ship.shipId, goal.targetSystemId, state.tick)
                } else {
                    System.err.println("[System] ${ship.shipId} despawned (left bounds)")
                    // Молчаливое исчезновение читалось игроком как баг: «кто-то
                    // даже исчез». Показываем в HUD с явной причиной.
                    transferNoticeSink?.invoke(ship.shipId, null, state.tick)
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
                    // Если у NPC есть явная цель `JumpTo` — летим туда, а не
                    // в тот jump point, в чей радиус случайно попали.
                    val goal = instanceRegistry.getState(existing.instanceId)?.goal
                    val targetSystem = (goal as? NpcGoal.JumpTo)?.targetSystemId
                        ?: jp.targetSystemId
                    instanceRegistry.update(existing.copy(
                        location = InstanceLocation.InTransit(
                            fromSystemId = map.id,
                            toSystemId = targetSystem,
                            arrivalTick = state.tick + NPC_TRANSIT_TICKS
                        ),
                        state = InstanceState.FLED
                    ))
                    System.err.println("[System] ${ship.shipId} escaped via jump point → $targetSystem")
                    transferNoticeSink?.invoke(ship.shipId, targetSystem, state.tick)
                }
                s = s.withoutShip(ship.shipId)
            }
            replaceState(s)
        }

        repeat(n) {
            val physicsStartState = state
            // TD-63: учёт хода. Один тик = один тик хода.
            //
            // `worldPhase` в RESOLVING — значит этот тик принадлежит ходу.
            // Запоминаем ДО декремента: на последнем тике фаза уходит в PLANNING,
            // но боевая ветка всё ещё должна отработать — иначе combatState
            // навсегда останется в RESOLVING с tickRemaining=1, и следующий ход
            // в бой не пустит (симптом: «после хода нельзя навести оружие»).
            val tickBelongsToTurn = worldPhase == WorldPhase.RESOLVING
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
            if (cs != null && tickBelongsToTurn) {
                val beforeResolving = cs.isResolving
                if (beforeResolving) {
                    val afterFire = if (cs.tickRemaining == cs.resolutionTicksTotal) {
                        val (fired, shots) = combatEngine.resolveFire(
                            systemState = state,
                            plans = cs.plans,
                            weaponResolver = weaponResolver,
                            map = map,
                            // TD-109c: окно залпа = фаза RESOLVING целиком.
                            resolutionTicksTotal = cs.resolutionTicksTotal,
                            moduleDurability = moduleDurability,
                        )
                        lastCombatShots = shots
                        fired
                    } else {
                        state
                    }
                    val newTickRemaining = (cs.tickRemaining - 1).coerceAtLeast(0)
                    // TD-88: scheduler.processTick() → CombatTickTask (priority=10)
                    // + RepairDroidTask (priority=20). Один путь исполнения,
                    // никаких when-веток в SystemSession.
                    val newState = scheduler.processTick(state.tick.toInt(), afterFire) as SystemState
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
                    state = physics.advance(afterFire, state)
                    combatState = combatState?.copy(systemState = state)

                    // Износ модулей: ровно один раз за боевой ход, как регенерация (TD-161).
                    // Форсаж (allocation > 100%) изнашивает модуль, недокорм — нет.
                    if (newTickRemaining == 0) {
                        applyModuleWear()
                    }

                    // TD-22c: spawn loot for ships that died during combat this tick.
                    spawnLootForDeadShips()

                    // TD-22c: pull loop — двигает лут к кораблям, публикует pickup.
                    state = processLootPull(state)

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
                // Прибывшие в эту систему, пока игрок уже в ней.
                // `populate()` вызывается только при создании сессии;
                // если система уже в кеше, NPC из transit не появлялся
                // никогда — «улетает и нигде не появляется».
                // materializeOne идемпотентен: для летящего возвращает null.
                instanceRegistry.all()
                    .filter { inst ->
                        inst.location is InstanceLocation.InSystem &&
                            (inst.location as InstanceLocation.InSystem).systemId == map.id &&
                            inst.state == InstanceState.ALIVE &&
                            state.findShip(inst.instanceId) == null
                    }
                    .sortedBy { it.instanceId } // детерминизм: порядок Map не гарантирован
                    .forEach { inst ->
                        val materialized = systemSpawner?.materializeOne(
                            instanceId = inst.instanceId,
                            systemId = map.id,
                            seed = map.id.hashCode().toLong() + state.tick,
                        )
                        if (materialized != null) {
                            state = state.withShip(materialized)
                        }
                    }

                // Получить активные NPC инстансы в текущей системе
                // Детерминизм: порядок Map не гарантирован (см. цикл materialize выше).
                // Без сортировки NPC обновляются в порядке вставки в реестр, а он зависит
                // от истории прибытия кораблей — реплей и кооп расходятся.
                val activeNpcs = instanceRegistry.all()
                    .filter { inst ->
                        inst.location is InstanceLocation.InSystem &&
                            (inst.location as InstanceLocation.InSystem).systemId == map.id &&
                            inst.state == InstanceState.ALIVE
                    }
                    .sortedBy { it.instanceId }

                // Обновить поведение каждого NPC
                activeNpcs.forEach { inst ->
                    val ship = state.findShip(inst.instanceId) ?: return@forEach

                    // Пропустить, если в бою (AIPilot управляет)
                    val inCombat = combatState?.plans?.containsKey(inst.instanceId) == true
                    if (inCombat) return@forEach

                    // Получить состояние NPC или определить роль из controller
                    val npcState = instanceRegistry.getState(inst.instanceId)
                    val role = npcState?.role ?: NpcRole.fromControllerType(ship.controller)

                    // Навыки пилота из blueprint — влияют на выбор цели
                    // (опытный охотнее патрулирует и преследует, торговец — торгует).
                    val skills = ship.blueprintId?.let { pilotSkillsFor(it) } ?: emptyMap()

                    // Обновить цель через NpcBehavior
                    //
                    // Сид считается НА КОРАБЛЬ, а не на тик.
                    //
                    // Раньше здесь стояло `Random(map.id.hashCode() + tick)`:
                    // один экземпляр на весь цикл, и каждый `nextInt` внутри
                    // сдвигал последовательность для следующего корабля.
                    // Любое изменение порядка обхода или числа кораблей
                    // меняло поведение всех остальных — при реплее и в коопе
                    // это расхождение, которое ищут неделями.
                    NpcBehavior.update(
                        instanceId = inst.instanceId,
                        shipId = inst.instanceId,
                        role = role,
                        registry = instanceRegistry,
                        systemState = state,
                        systemMap = map,
                        tick = state.tick,
                        rng = Random(
                            map.id.hashCode().toLong() + state.tick * 31L + inst.instanceId.hashCode()
                        ),
                        isHostile = isHostile,
                        reputationResolver = reputationResolver,
                        pilotSkills = skills
                    )

                    // Получить обновлённое состояние и waypoint
                    val updatedState = instanceRegistry.getState(inst.instanceId) ?: return@forEach

                    // TD-79b (фикс A + страховка): ставим waypoint при СМЕНЕ goal
                    // ИЛИ если у корабля пропала цель (автопилот прибыл и обнулил её).
                    // Без второй части NPC «застывает» после прибытия и никогда не доходит до DockAt.
                    val goalChanged = updatedState.goal != updatedState.lastWaypointGoal
                    val targetMissing = ship.targetCoordinates == null
                    if (goalChanged || targetMissing) {
                        val waypoint = NpcNavigator.waypointFor(
                            goal = updatedState.goal,
                            currentPosition = ship.coordinates,
                            systemState = state,
                            systemMap = map,
                            tick = state.tick
                        )
                        val updatedShip = ship.copy(
                            targetCoordinates = waypoint,
                            targetFloatX = waypoint?.x?.toFloat(),
                            targetFloatY = waypoint?.y?.toFloat(),
                            targetObjectId = null
                        )
                        state = state.copy(ships = state.ships + (ship.shipId to updatedShip))
                        // lastWaypointGoal обновляем только при смене goal —
                        // страховка не должна «прилипать» к тому же goal навсегда.
                        if (goalChanged) {
                            instanceRegistry.updateState(
                                inst.instanceId,
                                updatedState.copy(lastWaypointGoal = updatedState.goal)
                            )
                        }
                    }
                }

                // TD-79b: обработка посадки/вылета (ангары).
                processHangarTransitions()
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
            state = physics.advance(physicsStartState, state)
            time = time.advance()
        }

        // TD-79b-anim: к моменту паузы (PLANNING) анимации должны быть ДОИГРАНЫ —
        // никаких полупрозрачных кораблей в паузе.
        if (worldPhase == WorldPhase.PLANNING) {
            finalizeNpcAnimations()
        }

        // TD-78 Step 5: Flush dirty NPC states after turn
        instanceRegistry?.flushDirty()

        return OnCraftResult.Success(state)
    }

    /**
     * TD-79b-anim: форсированно завершить фазы посадки/вылета при выходе из RESOLVING.
     * - Landing в процессе → немедленно в InHangar (убрать ShipInSpace).
     * - Takeoff в процессе → alpha = 1 (phaseStartTick = 0 — давно прошел).
     */
    private fun finalizeNpcAnimations() {
        val registry = instanceRegistry ?: return
        for (inst in registry.all()) {
            if (inst.state != InstanceState.ALIVE) continue
            val st = registry.getState(inst.instanceId) ?: continue
            when (val goal = st.goal) {
                is NpcGoal.Landing -> {
                    val ship = state.findShip(inst.instanceId)
                    if (ship == null) {
                        registry.update(inst.copy(state = InstanceState.DEAD))
                        continue
                    }
                    // Согласовано с `processHangarTransitions`: слишком далеко —
                    // посадка откатывается в TravelTo, а не телепортирует в ангар.
                    // Без этой проверки можно было «сесть» из другого конца системы.
                    val targetPos = resolveTargetFloat(goal.targetObjectId, state.tick)
                    val dist = targetPos?.let {
                        org.oncraft.combat.model.ai.NpcAiMath.distance(
                            ship.positionFloat.first, ship.positionFloat.second, it.first, it.second,
                        )
                    }
                    if (dist == null || dist > org.oncraft.combat.model.ai.NpcAiMath.LANDING_COMPLETE_RADIUS) {
                        registry.updateState(
                            inst.instanceId,
                            st.copy(goal = NpcGoal.TravelTo(goal.targetObjectId), lastWaypointGoal = null),
                        )
                        continue
                    }
                    state = state.withoutShip(inst.instanceId)
                    val hangar = HangarLocation(objectId = goal.targetObjectId, systemId = map.id)
                    registry.update(inst.copy(
                        location = InstanceLocation.InHangar(hangar, takeoffCoordinates = ship.coordinates)
                    ))
                    val waitTime = rngFor(inst.instanceId).nextInt(180, 301).toLong()
                    // АБЬЮЗ-фикс: сохранить прочность при посадке. Без этого
                    // раненый NPC садился с 20% HP и вылетал невредимым —
                    // rebuildShip собирал корабль заново и лечил до максимума.
                    val percent = org.oncraft.world.model.HullPercent
                        .fromHp(ship.ship.hullHp, ship.ship.maxHullHp)
                    registry.updateState(inst.instanceId, st.copy(goal = NpcGoal.WaitInHangar(state.tick + waitTime), hullPercent = percent))
                }
                is NpcGoal.Takeoff -> {
                    // Полностью проявлен: phaseStartTick = 0 → progress >= duration.
                    registry.updateState(inst.instanceId, st.copy(phaseStartTick = 0L))
                }
                else -> {}
            }
        }
    }

    override fun setTimeScale(scale: TimeScale) {
        time = time.withScale(scale)
    }

    /**
     * Продвинуть только игровое время, не выполняя логический тик.
     *
     * Нужно для посадки/взлёта/прыжка: раньше UI писал сюда напрямую
     * (`session.time = …`). Замена на `tick(90)` не эквивалентна: `tick`
     * прокручивает бой, AI и движение.
     */
    override fun advanceTime(seconds: Double) {
        if (seconds <= 0.0) return
        val perTick = time.secondsPerTick
        if (perTick <= 0.0) return
        val ticks = kotlin.math.ceil(seconds / perTick).toLong().coerceAtLeast(0L)
        time = time.copy(tick = time.tick + ticks)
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
        logCommand(CommandKind.TURN_START)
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
        logCommand(CommandKind.COMBAT_WAYPOINT, CommandPayload.encode(coords))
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
        logCommand(
            CommandKind.COMBAT_WAYPOINT_OBJECT,
            CommandPayload.encode(mapOf("objectId" to objectId, "coords" to coords)),
        )
        val plan = cs.planFor(playerShipId).withWaypointObject(objectId, coords)
        combatState = cs.withPlan(plan)
        return OnCraftResult.Success(combatState!!)
    }

    /**
     * TD-230 Фаза 4: waypoint к объекту по одному id.
     *
     * Нужен реплею: в лог пишется только `objectId`, а координаты объект
     * имеет разные на каждом тике. Резолв делается здесь — на **текущем**
     * тике, что даёт ту же точку, что игрок видел вживую.
     */
    fun combatSetWaypointObjectById(objectId: String): OnCraftResult<CombatState> {
        val coords = resolveTarget(objectId)
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Target not found: $objectId")
            )
        return combatSetWaypointObject(objectId, coords)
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
        logCommand(
            CommandKind.COMBAT_TARGET,
            CommandPayload.encode(mapOf("targetShipId" to targetShipId)),
        )
        val plan = cs.planFor(playerShipId).withTarget(targetShipId)
        combatState = cs.withPlan(plan)
        return OnCraftResult.Success(combatState!!)
    }

    /**
     * SR2-модель (2026-10-21): назначить цель конкретному оружию.
     *
     * `slotIndex` — индекс слота на корабле игрока, `targetShipId` — цель
     * (null снимает наведение с этого оружия и возвращает его к общему `target`).
     * Модель не знает, сколько оружий у корабля: работает для любого числа.
     */
    override fun combatSetWeaponTarget(slotIndex: Int, targetShipId: String?): OnCraftResult<CombatState> {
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
        logCommand(
            CommandKind.WEAPON_TARGET,
            CommandPayload.encode(
                mapOf("slotIndex" to slotIndex, "targetShipId" to targetShipId),
            ),
        )
        val plan = cs.planFor(playerShipId).withWeaponTarget(slotIndex, targetShipId)
        combatState = cs.withPlan(plan)
        return OnCraftResult.Success(combatState!!)
    }

    /** Снять все пер-оружийные наведения (кнопка «сбросить»). */
    fun clearWeaponTargets(): OnCraftResult<CombatState> {
        val cs = combatState ?: return OnCraftResult.Failure(
            OnCraftError.EngineError("No active combat")
        )
        logCommand(CommandKind.WEAPON_TARGETS_CLEAR)
        val plan = cs.planFor(playerShipId).copy(weaponTargets = emptyMap())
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
    override fun tryAutoContinueTurn(): Boolean {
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
        logCommand(CommandKind.COMBAT_START, CommandPayload.encode(mapOf("enemyShipId" to enemyShipId)))
        val initial = CombatState(
            systemState = state,
            phase = CombatPhase.PLANNING
        )
        combatState = initial
        worldPhase = WorldPhase.PLANNING
        // TD-AUDIT: перерегистрируем периодические боевые задачи под РЕАЛЬНУЮ
        // длину хода. Раньше `RepairDroidTask` и `DamageOverTimeTask` были
        // зашиты с `intervalTicksParam = 90`, а `resolutionTicksTotal`
        // считается как `combatTickSeconds × LOGIC_HZ`. При другом
        // `combatTickSeconds` регенерация и DoT срабатывали бы не в конце
        // хода, а посреди него — баланс ломался бы молча.
        val turnTicks = initial.resolutionTicksTotal.coerceAtLeast(1)
        scheduler.register(RepairDroidTask(intervalTicksParam = turnTicks))
        scheduler.register(
            DamageOverTimeTask(intervalTicksParam = turnTicks, eventBus = eventBus)
        )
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
        logCommand(CommandKind.COMBAT_END)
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

    fun destroyAsteroid(entityId: String): Boolean {
        val source = asteroidBodyDefinitions[entityId] ?: return false
        val body = physics.body(entityId)
        if (body?.type != org.oncraft.physics.BodyType.DYNAMIC) return false
        val recipe = AsteroidPhysicsRecipe.fragmentsFor(source.copy(transform = body.transform))
        if (!physics.destroyWithFragments(recipe)) return false
        logCommand(
            CommandKind.ASTEROID_DESTROY,
            CommandPayload.encode(mapOf("targetId" to entityId)),
        )
        return true
    }

    override fun replaceState(newState: SystemState) {
        physics.replaceState(newState)
        state = newState.copy(physics = physics.snapshot())
    }

    /**
     * TD-230 Фаза 4: проиграть команды на этой сессии.
     *
     * Сессия уже создана из состояния снапшота, поэтому реплей только
     * докручивает тики и применяет команды. Используется после
     * `SessionSnapshotter.restore`.
     */
    fun replayCommands(commands: List<org.oncraft.replay.model.LoggedCommand>, targetTick: Long):
        org.oncraft.replay.log.ReplayResult = org.oncraft.replay.log.ReplayEngine.replay(
        startTick = state.tick,
        commands = commands,
        targetTick = targetTick,
        tickOnce = { tick(1) },
        executor = SessionCommandExecutor(this),
    )

    /**
     * TD-79b: переходы ангара (посадка/вылет). Вызывается каждый тик в RESOLVING.
     *
     * Landing: по истечении untilTick — убрать ShipInSpace, PersistentInstance → InHangar.
     *          если корабль убит/исчез — Landing отменяется, PersistentInstance → DEAD.
     * WaitInHangar: по истечении untilTick — goal → Takeoff.
     * Takeoff: создать ShipInSpace на сохранённых координатах, → InSystem, goal → TravelTo.
     */
    private fun processHangarTransitions() {
        val registry = instanceRegistry ?: return
        val tick = state.tick
        
        // TD-81 DEBUG: временное логирование для диагностики цикла Takeoff ↔ Landing
        val DEBUG_LANDING_ZONE = System.getProperty("oncraft.debug.landingZone", "false").toBoolean()

        // Кеш пула целей (один раз на тик, не на NPC).
        var targetsCache: List<String>? = null

        // Один проход по всем NPC (перф: раньше было 3× all() на каждый тик).
        for (inst in registry.all()) {
            if (inst.state != InstanceState.ALIVE) continue
            val st = registry.getState(inst.instanceId) ?: continue
            val goal = st.goal

            when (goal) {
                // --- 1. Посадка: NPC в космосе с goal = Landing ---
                is NpcGoal.Landing -> {
                    val ship = state.findShip(inst.instanceId)
                    if (ship == null) {
                        // Корабль уничтожен/исчез — посадка отменяется, NPC мёртв.
                        registry.update(inst.copy(state = InstanceState.DEAD))
                        continue
                    }
                    // TD-81 (Landing Zone): корабль НЕ движется — растворяется в зоне.
                    // Автопилот выключен (waypoint = null), velocity обнуляем.
                    val stoppedShip = ship.copy(
                        targetCoordinates = null,
                        targetFloatX = null,
                        targetFloatY = null,
                        targetObjectId = null,
                        velocity = org.oncraft.system.state.Velocity.ZERO
                    )
                    state = state.copy(ships = state.ships + (inst.instanceId to stoppedShip))
                    if (tick >= goal.untilTick) {
                        val targetPosition = resolveTargetFloat(goal.targetObjectId, tick)
                        val landingDistance = targetPosition?.let { target ->
                            org.oncraft.combat.model.ai.NpcAiMath.distance(
                                ship.positionFloat.first, ship.positionFloat.second,
                                target.first, target.second
                            )
                        }
                        val landingLimit = org.oncraft.combat.model.ai.NpcAiMath.LANDING_COMPLETE_RADIUS
                        if (landingDistance == null || landingDistance > landingLimit) {
                            // Landing freezes movement, but cannot complete outside its target zone.
                            registry.updateState(
                                inst.instanceId,
                                st.copy(goal = NpcGoal.TravelTo(goal.targetObjectId), lastWaypointGoal = null)
                            )
                            continue
                        }
                        // TD-81 DEBUG: логируем завершение посадки
                        if (DEBUG_LANDING_ZONE) {
                            val role = st.role
                            println("[t=$tick] LANDED: ${inst.instanceId.take(8)} role=$role obj=${goal.targetObjectId} pos=(${ship.coordinates})")
                        }
                        
                        state = state.withoutShip(inst.instanceId)
                        val hangar = HangarLocation(objectId = goal.targetObjectId, systemId = map.id)
                        registry.update(inst.copy(
                            location = InstanceLocation.InHangar(hangar, takeoffCoordinates = ship.coordinates)
                        ))
                        val waitTime = rngFor(inst.instanceId).nextInt(180, 301).toLong()
                        // АБЬЮЗ-фикс: сохранить прочность при посадке (см. finalizeNpcAnimations).
                        val percent = org.oncraft.world.model.HullPercent
                            .fromHp(ship.ship.hullHp, ship.ship.maxHullHp)
                        // TD-78 Step 6 (регрессия 95a8fbd, баг 3): в ангаре торговец в безопасности —
                        // сбрасываем flee-состояние, чтобы после вылета не быть «вечно в панике».
                        registry.updateState(
                            inst.instanceId,
                            st.copy(
                                goal = NpcGoal.WaitInHangar(tick + waitTime),
                                isFleeing = false,
                                hullPercent = percent,
                            )
                        )
                    } else {
                        // TD-85: во время Landing корабль следует за планетой.
                        // Планета движется по орбите (positionAtFloat(tick)),
                        // но ship.positionFloat застыл. Без этого NPC «висит в пустоте».
                        //
                        // ВАЖНО (баг «не могут приземлиться»): берём **свежие**
                        // координаты из `state`, а не из локального `ship` — тот
                        // снят до записи `stoppedShip` выше. Иначе дрейф каждый
                        // тик стартует с одного и того же места и не накапливается.
                        //
                        // И velocity НЕ выставляем: `FlightEngine.tick()` ниже
                        // сам сдвигает корабль на velocity, и дрейф проезжал бы
                        // двойное расстояние за тик.
                        val live = state.findShip(inst.instanceId) ?: ship
                        val hangarPos = resolveTargetFloat(goal.targetObjectId, tick)
                        if (hangarPos != null) {
                            val (px, py) = hangarPos
                            val currentCoords = live.coordinates
                            // За HANGAR_LANDING_TICKS (10) цель сдвигается на
                            // десятки units. Шаг = 1/10 остатка — плавно и сходится.
                            val dx = (px - currentCoords.x) / 10.0
                            val dy = (py - currentCoords.y) / 10.0
                            val driftedShip = live.copy(
                                coordinates = Coordinates(
                                    (currentCoords.x + dx).toInt(),
                                    (currentCoords.y + dy).toInt()
                                ),
                                velocity = Velocity.ZERO,
                            )
                            state = state.copy(ships = state.ships + (inst.instanceId to driftedShip))
                        }
                    }
                }

                // --- 2. Стоянка в ангаре: WaitInHangar истёк → Takeoff ---
                is NpcGoal.WaitInHangar -> {
                    val loc = inst.location as? InstanceLocation.InHangar ?: continue
                    // Минимальная экономика: кредиты двигаются, пока NPC в ангаре.
                    // Возврат null — менять нечего, лишний updateState не нужен.
                    org.oncraft.world.engine.NpcEconomy
                        .tick(st, inst, loc.hangar, tick)
                        ?.let { registry.updateState(inst.instanceId, it) }
                    if (tick < goal.untilTick) continue
                    if (targetsCache == null) targetsCache = tradeTargetIds()
                    val target = targetsCache.randomOrNull(rngFor(inst.instanceId)) ?: continue
                    // TD-79b-anim: фиксируем старт фазы вылета для alpha-анимации.
                    registry.updateState(inst.instanceId, st.copy(
                        goal = NpcGoal.Takeoff(target),
                        phaseStartTick = tick
                    ))
                }

                // --- 3. Вылет: NPC в ангаре с goal = Takeoff ---
                is NpcGoal.Takeoff -> {
                    // TODO: TD-XX pirate raid affects reputation, patrol response
                    val loc = inst.location as? InstanceLocation.InHangar ?: continue
                    val factory = npcShipFactory ?: continue
                    // TD-81 (Landing Zone): вылет на границе зоны (не в точных координатах).
                    val hangarPos = map.positionOf(loc.hangar.objectId, tick)
                    val takeoffPos = hangarPos
                        ?.let { p ->
                            org.oncraft.combat.model.ai.NpcAiMath.takeoffSpawn(p, rngFor(inst.instanceId))
                        }
                        ?: loc.takeoffCoordinates
                    
                    // TD-81 DEBUG: логируем спавн
                    if (DEBUG_LANDING_ZONE && hangarPos != null) {
                        val distToHangar = kotlin.math.sqrt(
                            (takeoffPos.x - hangarPos.x).toDouble().let { it * it } +
                            (takeoffPos.y - hangarPos.y).toDouble().let { it * it }
                        )
                        val role = st.role
                        println("[t=$tick] TAKEOFF: ${inst.instanceId.take(8)} role=$role obj=${loc.hangar.objectId} " +
                            "spawn=($takeoffPos) hangar=($hangarPos) distToHangar=${distToHangar.toInt()}")
                    }
                    
                    val ship = factory(inst, takeoffPos)
                    if (ship == null) {
                        // TD-79b (фикс E2): retry, не более MAX попыток → DEAD.
                        val attempts = st.busyUntilTick
                        if (attempts >= MAX_TAKEOFF_ATTEMPTS) {
                            registry.update(inst.copy(state = InstanceState.DEAD))
                        } else {
                            registry.updateState(inst.instanceId, st.copy(
                                goal = NpcGoal.WaitInHangar(tick + TAKEOFF_RETRY_TICKS),
                                busyUntilTick = attempts + 1
                            ))
                        }
                        continue
                    }
                    state = state.withShip(ship)
                    registry.update(inst.copy(
                        location = InstanceLocation.InSystem(map.id, takeoffPos)
                    ))
                    // TD-79b (фикс B): goal по роли.
                    // PATROL не умеет TravelTo (decidePatrol: только Idle → Patrol),
                    // поэтому ему ставим Idle — decidePatrol сам сгенерирует waypoints.
                    // Остальным — TravelTo к цели вылета.
                    val role = NpcRole.fromControllerType(ship.controller)
                    val nextGoal = if (role == NpcRole.PATROL) {
                        NpcGoal.Idle
                    } else {
                        NpcGoal.TravelTo(goal.targetObjectId)
                    }
                    registry.updateState(inst.instanceId, st.copy(
                        goal = nextGoal,
                        busyUntilTick = 0,
                        lastWaypointGoal = null  // новый goal — нужен свежий waypoint
                    ))
                }

                else -> {}  // не ангарный goal
            }
        }
    }

    /** Детерминированный RNG для NPC (TD-78: seeded). */
    private fun rngFor(instanceId: String): Random =
        Random(map.id.hashCode().toLong() + state.tick + instanceId.hashCode())

    /** ID целей вылета из ангара = объекты с ангаром (SPACEPORT / станции).
     *  TD-79b (бонус): один источник правды с пулом полёта NpcBehavior.tradeTargets.
     */
    private fun tradeTargetIds(): List<String> =
        map.hangarObjectIds()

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
        logCommand(
            CommandKind.AUTOPILOT_TARGET_BY_ID,
            CommandPayload.encode(mapOf("targetId" to targetId)),
        )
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
     * Радиус ленд-зоны планеты.
     *
     * Привязан к РЕНДЕРУ (`SystemMapView` рисует планету радиусом
     * `radius * 0.52`). Менять здесь — значит изменить и визуальный размер,
     * иначе игрок будет садиться в пустоту или наоборот не сможет сесть,
     * визуально находясь на поверхности.
     */
    private fun landingRadiusOf(planet: org.oncraft.space.model.Planet): Double =
        (planet.radius * 0.52f + 2f).coerceAtLeast(8f).toDouble()

    /** Радиус ленд-зоны луны (тот же закон, что в рендере — `radius * 1.2`). */
    private fun landingRadiusOf(moon: org.oncraft.space.model.Moon): Double =
        (moon.radius * 1.2f + 2f).coerceAtLeast(5f).toDouble()

    /**
     * Посадить на планету или луну, если рядом.
     *
     * Владелец 2026-10-25: садиться можно в **любую точку** ленд-зоны,
     * а не только в центр. Поэтому проверяется расстояние до цепочки
     * «точка клика → центр»: если игрок в зоне, посадка разрешена.
     */
    override fun canLand(targetId: String): Boolean {
        val ship = playerShip() ?: return false
        val tick = state.tick

        val shipPosition = ship.positionFloat
        fun distanceTo(position: Pair<Float, Float>): Double {
            val dx = (shipPosition.first - position.first).toDouble()
            val dy = (shipPosition.second - position.second).toDouble()
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }

        map.findPlanet(targetId)?.let { planet ->
            return distanceTo(planet.positionAtFloat(tick)) <=
                landingRadiusOf(planet) + LANDING_ARRIVAL_TOLERANCE
        }

        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                return distanceTo(planet.positionOfMoonFloat(moon, tick)) <=
                    landingRadiusOf(moon) + LANDING_ARRIVAL_TOLERANCE
            }
        }

        return false
    }

    /**
     * Ближайшая к кораблю валидная точка посадки на планете/луне.
     *
     * Владелец хотел «нажимаешь waypoint и он знает, где ленд-зона ближе
     * и красиво в неё приземляется». Здесь выбирается точка на границе
     * ленд-зоны со стороны корабля: она ближайшая и даёт прямолинейный
     * подлёт без разворотов.
     *
     * Возвращает `null`, если цель не планета/луна, корабля нет или
     * целочисленная точка не может соблюсти зазор и границу зоны.
     * Координаты — в тех же единицах, что и `positionAt`.
     *
     * Если корабль уже ВНУТРИ зоны — возвращается его текущая позиция:
     * садиться на месте, а не уезжать к краю.
     *
     * ## Почему точка внутри, а не на границе (2026-10-26)
     *
     * Раньше возвращалась точка ровно на `radius`. Автопилот тормозит по
     * `safeSpeed = sqrt(2·maxDecel·dist)` и **останавливается на границе**,
     * а `canLand` проверяет `<= radius` с погрешностью округления координат
     * в `Coordinates.toInt()`. Корабль замирал на волоске от посадки и
     * посадка не срабатывала — это и был баг «автопилот не садится».
     *
     * Теперь цель рассчитывается от физического радиуса тела и корабля
     * с абсолютным зазором, затем ограничивается внутренней частью зоны.
     * Подлёт остаётся прямолинейным (та же сторона).
     */
    override fun nearestLandingPoint(targetId: String): Coordinates? {
        val ship = playerShip() ?: return null
        val tick = state.tick

        fun pointTowards(centerX: Float, centerY: Float, radius: Double, colliderRadius: Float): Coordinates? {
            val dx = ship.positionFloat.first - centerX
            val dy = ship.positionFloat.second - centerY
            val dist = kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
            // Уже в зоне — садимся там, где стоим.
            if (dist <= radius) {
                return Coordinates(
                    ship.positionFloat.first.toInt(),
                    ship.positionFloat.second.toInt(),
                )
            }
            val maxInside = (radius - LANDING_ZONE_MARGIN).coerceAtLeast(0.0)
            val minClearance = (colliderRadius + physics.collisionRadius(ship) + LANDING_CLEARANCE)
                .toDouble()
            val target = minClearance.coerceIn(0.0, maxInside)
            val k = (target / dist).toFloat()
            val idealX = centerX + dx * k
            val idealY = centerY + dy * k
            val floorX = kotlin.math.floor(idealX.toDouble()).toInt()
            val floorY = kotlin.math.floor(idealY.toDouble()).toInt()
            return listOf(
                floorX to floorY,
                floorX to floorY + 1,
                floorX + 1 to floorY,
                floorX + 1 to floorY + 1,
            ).filter { (x, y) ->
                val candidateDx = (x - centerX).toDouble()
                val candidateDy = (y - centerY).toDouble()
                val candidateDistance = kotlin.math.sqrt(
                    candidateDx * candidateDx + candidateDy * candidateDy,
                )
                candidateDistance >= minClearance && candidateDistance <= radius
            }.minWithOrNull(
                compareBy<Pair<Int, Int>>(
                    { (x, y) ->
                        val errorX = (x - idealX).toDouble()
                        val errorY = (y - idealY).toDouble()
                        errorX * errorX + errorY * errorY
                    },
                    { it.first },
                    { it.second },
                ),
            )?.let { (x, y) -> Coordinates(x, y) }
        }

        map.findPlanet(targetId)?.let { planet ->
            val pos = planet.positionAtFloat(tick)
            return pointTowards(pos.first, pos.second, landingRadiusOf(planet), physics.planetColliderRadius(planet))
        }

        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                val moonPos = planet.positionOfMoonFloat(moon, tick)
                return pointTowards(moonPos.first, moonPos.second, landingRadiusOf(moon), physics.moonColliderRadius(moon))
            }
        }

        return null
    }

    /**
     * TD-22b (Locator): можно ли взаимодействовать с целью (scan, dialogue).
     * Радиус — ShipInstance.interactionRadius игрока (0 без локатора).
     */
    override fun canInteract(playerShipId: String, targetShipId: String): Boolean {
        val player = state.findShip(playerShipId) ?: return false
        val target = state.findShip(targetShipId) ?: return false
        val dist = GridNavigator.distance(player.coordinates, target.coordinates)
        return dist <= player.ship.interactionRadius
    }

    /**
     * TD-22a (Scanner): можно ли сканировать цель.
     * Требует canInteract (локатор) + scannerPercent игрока > damageReduction цели.
     * Урон щита из stats["damageReduction"] — SHIELD_SPECIAL модуль.
     */
    override fun canScan(playerShipId: String, targetShipId: String): Boolean {
        if (!canInteract(playerShipId, targetShipId)) return false
        val player = state.findShip(playerShipId) ?: return false
        val target = state.findShip(targetShipId) ?: return false
        val playerScanner = player.ship.scannerPercent
        val targetShield = target.ship.stats["damageReduction"] ?: 0
        return playerScanner > targetShield
    }

    /**
     * Почему сканирование невозможно — для показа игроку.
     *
     * Правило живёт здесь, а не в UI: иначе ПКМ-меню и режим сканера
     * показывали бы разные причины.
     *
     * @return текст причины или `null`, если сканировать можно
     */
    override fun scanBlockReason(playerShipId: String, targetShipId: String): String? {
        val player = state.findShip(playerShipId) ?: return "корабля нет"
        val target = state.findShip(targetShipId) ?: return "цель не найдена"
        if (!canInteract(playerShipId, targetShipId)) return "не хватает дальности связи"
        val scan = player.ship.scannerPercent
        val shield = target.ship.stats["damageReduction"] ?: 0
        return if (scan > shield) null else "не хватает мощности сканера ($scan vs $shield)"
    }

    /**
     * Очистить автопилот. TD-66: доступно через FlightSession.
     */
    override fun clearAutopilot(): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        logCommand(CommandKind.CLEAR_AUTOPILOT)
        state = state.withShip(ship.copy(
            targetCoordinates = null,
            targetObjectId = null,
            targetFloatX = null,
            targetFloatY = null
        ))
        return OnCraftResult.Success(state)
    }

    /**
     * Начисление износа модулей за боевой ход (решение 2026-10-21).
     *
     * Изнашивает только форсаж (`allocation > 100`): недокорм —
     * осознанная экономия энергии, наказывать её поломкой нельзя.
     *
     * Прочность живёт в `ItemInstance.durability`. Здесь публикуются затронутые
     * слоты, чтобы слой игрока применил износ к их instance-backed предметам.
     */
    private fun applyModuleWear() {
        val player = state.findShip(playerShipId) ?: return
        val worn = player.ship.slots.filter { slot ->
            !slot.isEmpty && slot.isOverdriven &&
                slot.type != org.oncraft.entity.model.SlotType.HULL
        }
        if (worn.isEmpty()) return

        // Слой сессии не владеет инвентарём игрока: суммируем износ и публикуем
        // событие, чтобы PlayerSlices/UI применили его к ItemInstance.
        val totalWear = worn.size
        eventBus?.publish(
            org.oncraft.event.model.ModulesWorn(
                eventId = "wear-${map.id}-${state.tick}",
                timestampMs = EventFactory.at(state.tick),
                shipId = playerShipId,
                systemId = map.id,
                slotIndexes = worn.map { it.index },
                wearPerModule = 1,
                tick = state.tick,
            )
        )
        if (totalWear > 0) {
            System.err.println("[Wear] ${worn.size} module(s) worn at tick ${state.tick}")
        }
    }

    /**
     * Навыки пилота для blueprintId, с кэшем.
     *
     * Пустая мапа, если блюпринт не найден или у него нет пилота —
     * тогда considerations работают по-старому, без бонусов.
     */
    private fun pilotSkillsFor(blueprintId: String): Map<String, Int> =
        pilotSkillsCache.getOrPut(blueprintId) {
            blueprintRegistry.all()
                .firstOrNull { it.id == blueprintId }
                ?.pilot
                ?.skills
                ?: emptyMap()
        }

    /**
     * TD-22c: спавн лута за корабли, убитые в боевом тике.
     * Вызывается сразу после replaceState(updated.systemState) — корабли уже мёртвы.
     */
    private fun spawnLootForDeadShips() {
        val deadThisTick = state.ships.keys.filter { id ->
            val prevAlive = id in lastAliveShipIds
            val ship = state.findShip(id)
            prevAlive && (ship == null || !ship.ship.isAlive)
        }
        if (deadThisTick.isEmpty()) {
            lastAliveShipIds = state.ships.keys
            return
        }
        val rng = Random(map.id.hashCode().toLong() + state.tick)
        for (shipId in deadThisTick) {
            val ship = state.findShip(shipId) ?: continue
            val bp = blueprintRegistry.all().find { it.id == ship.blueprintId } ?: continue
            if (bp.loot.isEmpty()) continue
            val items = lootRoller.roll(bp.loot, rng)
            if (items.isEmpty()) continue
            val drop = LootDrop(
                id = "loot-${shipId.take(8)}-${state.tick}",
                systemId = map.id,
                x = ship.positionFloat.first,
                y = ship.positionFloat.second,
                items = items,
                originShipId = shipId,
            )
            state = state.withLootDrop(drop)
        }
        lastAliveShipIds = state.ships.keys
    }

    /**
     * TD-22c: игрок кликнул «Подобрать» на луте.
     * Проверяет grabRadius, ставит pullingTowards. Pull loop подхватит.
     */
    override fun requestPickup(lootId: String, shipId: String): Boolean {
        val ship = state.findShip(shipId) ?: return false
        val loot = state.lootDrops.find { it.id == lootId } ?: return false
        val dx = ship.positionFloat.first - loot.x
        val dy = ship.positionFloat.second - loot.y
        val dist = kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
        if (dist > ship.ship.grabRadius) return false
        logCommand(
            CommandKind.PICKUP_LOOT,
            CommandPayload.encode(mapOf("lootId" to lootId, "shipId" to shipId)),
        )
        state = state.updateShip(shipId) { it.copy(pullingTowards = lootId) }
        return true
    }

    /**
     * TD-22c: pull loop — двигает лут к кораблям с pullingTowards.
     * При dist < PICKUP_DISTANCE — публикует LootPickedUpEvent, удаляет лут.
     */
    private fun processLootPull(initial: SystemState): SystemState {
        var s = initial
        for ((shipId, ship) in initial.ships) {
            val lootId = ship.pullingTowards ?: continue
            val loot = s.lootDrops.find { it.id == lootId }
            if (loot == null) {
                s = s.updateShip(shipId) { it.copy(pullingTowards = null) }
                continue
            }
            val dx = ship.positionFloat.first - loot.x
            val dy = ship.positionFloat.second - loot.y
            val dist = kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
            if (dist < PICKUP_DISTANCE) {
                eventBus?.publish(LootPickedUpEvent(
                    eventId = EventFactory.nextId(),
                    timestampMs = EventFactory.at(state.tick),
                    systemId = map.id,
                    playerShipId = shipId,
                    items = loot.items,
                ))
                s = s.withoutLootDrop(lootId)
                s = s.updateShip(shipId) { it.copy(pullingTowards = null) }
            } else {
                val speed = ship.ship.pullSpeed.coerceAtLeast(1).toFloat()
                val nx = loot.x + (dx / dist).toFloat() * speed
                val ny = loot.y + (dy / dist).toFloat() * speed
                s = s.updateLootDrop(lootId) { it.copy(x = nx, y = ny) }
            }
        }
        return s
    }

    /**
     * Переместить ship на позицию планеты/луны (после land).
     * Чтобы при takeoff ship стартовал от планеты, не от старой точки.
     */
    override fun teleportPlayerTo(targetId: String): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val coords = resolveTarget(targetId)
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Target not found: $targetId")
            )
        logCommand(
            CommandKind.TELEPORT_PLAYER,
            CommandPayload.encode(mapOf("targetId" to targetId)),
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
        /** TD-22c: расстояние подбора лута. */
        const val PICKUP_DISTANCE: Float = 5f

        /** Абсолютный зазор между физическими поверхностями при посадке. */
        const val LANDING_CLEARANCE: Float = 0.5f

        /** Запас от границы ленд-зоны против округления координат. */
        const val LANDING_ZONE_MARGIN: Double = 0.5

        /** Допуск на остановку автопилота и целочисленные координаты подхода. */
        const val LANDING_ARRIVAL_TOLERANCE: Double = 1.0

        /** Сколько тиков NPC летит в транзите между системами (30 сек при 30 Гц). */
        const val NPC_TRANSIT_TICKS: Long = 900L

        /** TD-63 §2: длина хода в тиках (3 сек при LOGIC_HZ=30). */
        const val TURN_TICKS: Int = 90

        /** TD-79b (фикс E2): максимум попыток вылета перед DEAD. */
        const val MAX_TAKEOFF_ATTEMPTS: Long = 3L

        /** TD-79b (фикс E2): пауза между попытками вылета (тиков). */
        const val TAKEOFF_RETRY_TICKS: Long = 30L

        /**
         * TD-79b-anim: длина визуальной фазы вылета (тиков) — для alpha-проявления.
         *
         * Источник правды — [org.oncraft.session.api.SessionConstants]:
         * UI больше не тянет `:slices-session` ради одного числа.
         */
        const val TAKEOFF_TICKS: Long = org.oncraft.session.api.SessionConstants.TAKEOFF_TICKS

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
