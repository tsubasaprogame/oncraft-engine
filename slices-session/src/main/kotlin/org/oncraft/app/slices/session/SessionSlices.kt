package org.oncraft.app.slices.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.app.ship.createStarterShip
import org.oncraft.app.ship.normalizePlayerModules
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.source.FileSystemMapSource
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.domain.DomainSlices
import org.oncraft.app.slices.player.PlayerSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.app.system.ReputationEngineAdapter
import org.oncraft.app.system.SystemSession
import org.oncraft.app.system.SystemSpawner
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.core.errors.Result
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.activity.PlayerItemChecker
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.event.model.EventListener
import org.oncraft.market.engine.MarketEngine
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.withReputation
import org.oncraft.player.model.withShip
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.model.ReputationThresholds
import org.oncraft.ship.model.ShipInstance
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.ReputationResolver

/**
 * TD-6c: SessionSlices — runtime сессии.
 *
 * MVP:
 *  - AggregateTicker.NOOP, SystemRuntimeFactory.ROUND_TRIP_NOOP — заглушки.
 *
 * Правило: SessionSlices владеет runtime-инстансами, но НЕ PlayerState.
 * PlayerState — в PlayerEngine, который создан фабрикой из PlayerSlices.
 */
data class SessionSlices(
    val instanceRegistry: InstanceRegistry,
    val systemSpawner: SystemSpawner,
    val moduleWeaponResolver: ModuleWeaponResolver,
    val playerEngine: PlayerEngine,
    val playerShipRef: ShipInstance,
    val playerShipId: String,
    val dialogueActionApplier: PlayerDialogueActionApplier,
    val sessionCache: SessionCacheStore,
    val sessionLoader: (String) -> FlightSession?,
    val locationTransitions: LocationTransitionService,
    val interactions: InteractionSession,
    val aggregateTicker: AggregateTicker,
    /**
     * TD-20.7a: симуляция систем без игрока.
     *
     * Нужен снаружи для обратной записи состояния NPC при выходе из системы
     * ([dematerializeSystem]) — иначе мир забывает урон и смену груза.
     */
    val lodManager: org.oncraft.world.engine.LodManager? = null,
    /** TD-230 Фаза 3.5: автосейв по событиям и по тикам. */
    val autoSaveCoordinator: org.oncraft.replay.save.AutoSaveCoordinator,
    val runtimeFactory: SystemRuntimeFactory,
    val activitySlices: ActivitySlices,
    val quests: QuestSession,
    val marketSlices: MarketSlices,
    val reputationEngine: ReputationEngine,
    val lootRoller: LootRoller,
    val socialOrchestrator: SocialSessionOrchestrator,
    val reputationAdapter: ReputationEngineAdapter? = null,
    /**
     * TD-80: затухание репутации по игровым часам.
     *
     * Хранит якорь «до какого часа уже зачтено» — без него повторный
     * вызов поднимал бы репутацию бесконечно (формула не идемпотентна).
     * `null` — тесты без затухания (или старый сейв).
     */
    val reputationDecay: org.oncraft.reputation.engine.ReputationDecay? = null,
) : AutoCloseable {
    companion object {
        private fun createNewPlayer(
            playerId: String = "local_player",
        ): org.oncraft.player.model.PlayerState.Active {
            return org.oncraft.player.model.PlayerState.Active(
                playerId = playerId,
                name = "Ranger",
                credits = 1000L,
                inventory = org.oncraft.inventory.model.Inventory.EMPTY,
                reputation = emptyMap(),
                ship = null,
                version = 0L,
                locale = "en",
                missionLog = org.oncraft.player.model.MissionLog.EMPTY,
                brokenRefs = emptyList(),
                activities = org.oncraft.activity.model.ActivityState.EMPTY,
            )
        }

        fun load(
            config: AppConfig,
            core: CoreSlices,
            content: ContentSlices,
            registry: RegistrySlices,
            domain: DomainSlices,
            player: PlayerSlices,
            savedInstances: List<org.oncraft.world.model.PersistentInstance> = emptyList(),
        ): SessionSlices {
            // ACTIVITY Фаза 4b: ОДИН источник идентификатора игрока.
            //
            // До этого `"local_player"` был продублирован в нескольких
            // местах. Замена одного при забвении других дала бы состояние,
            // где квест считает игрока одним, а мультиплеер — другим.
            // Теперь всё идёт через `MultiplayerEngine.localPlayerId`.
            val localPlayerId = domain.multiplayerEngine.localPlayerId

            // 1. Загрузить PlayerState (suspend через runBlocking — временно)
            val loadResult = runBlocking { content.playerSource.load() }
            val initialPlayer = when (loadResult) {
                is Result.Success -> loadResult.value
                is Result.Failure -> {
                    System.err.println("[Session] No save found, creating new player: ${loadResult.error.message}")
                    createNewPlayer(localPlayerId)
                }
            }
            val normalizedPlayer = normalizePlayerModules(initialPlayer as PlayerState.Active, registry.module)

            // 2. PlayerEngine через фабрику (НЕ хранит в PlayerSlices)
            val playerEngine = player.playerFactory(localPlayerId, normalizedPlayer)

            // 4b: Activity actor + subscribe
            val activityEngine = ActivityEngine(
                registry.activity,
                registry.statConfigs,
                domain.galaxyEngine::matchesLocation,
            )
            val itemChecker = PlayerItemChecker(playerEngine)
            // ACTIVITY Фаза 5: ОДИН журнал на всю сессию.
            //
            // Раньше `AutoSaveCoordinator` получал свежий `CommandLog()`,
            // а `SystemSession` создавал свой собственный — то есть
            // автосейв сохранял пустой лог. Теперь экземпляр один:
            // его пишут сессия (полёт/бой) и ActivitySlices (квест),
            // его же сохраняет автосейв.
            val commandLog = org.oncraft.replay.log.CommandLog()

            val activitySlices = ActivitySlices(
                engine = activityEngine,
                registry = registry.activity,
                playerEngine = playerEngine,
                eventBus = core.eventBus,
                playerId = localPlayerId,
                itemChecker = itemChecker,
                statConfigs = registry.statConfigs,
                commandLog = commandLog,
            )
            val quests = QuestSessionImpl(
                activities = activitySlices,
                activityEngine = activityEngine,
                registry = registry.activity,
                playerEngine = playerEngine,
                playerId = localPlayerId,
                itemChecker = itemChecker,
            )
            // TD-140: миграция старых сейвов — инициализировать questStats.
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                activitySlices.migrateQuestStats()
            }
            core.eventBus.subscribe(EventListener { event ->
                activitySlices.enqueue(event)
            })

            // TD-80/3e-1: ReputationEngine (создаётся здесь, adapter подключится позже).
            val reputationEngine = ReputationEngine()

            // TD-22c: LootRoller — генерация лута при уничтожении кораблей.
            val lootRoller = LootRoller()

            // TD-22c: подписка на подбор лута — кладём items в inventory.
            core.eventBus.subscribe("loot.picked_up") { event ->
                if (event is org.oncraft.event.model.LootPickedUpEvent) {
                    runBlocking {
                        event.items.forEach { item ->
                            playerEngine.addItem(item.templateId, item.count)
                        }
                    }
                }
            }

            // Износ модулей при форсаже (решение 2026-10-21).
            // Сессия знает индекс слота, но не инстанс, поэтому применяет износ
            // этот слой: модуль изнашивается только пока стоит в слоте.
            val moduleWearApplier = ModuleWearApplier(playerEngine, core.eventBus, commandLog)
            core.eventBus.subscribe("modules.worn") { event ->
                if (event is org.oncraft.event.model.ModulesWorn) {
                    runBlocking { moduleWearApplier.apply(event) }
                }
            }

            // TD-230 Фаза 3.5: автосейв.
            //
            // Механизм был готов и покрыт тестами, но никто его не вызывал —
            // реплей без автосейва оставался невозможным. Ниже три части
            // собраны в одну точку; вызывающие дёргают `onEvent`/`onTick`.
            val autoSaveService = org.oncraft.replay.save.AutoSaveService(config.saveDir)
            val autoSaveCoordinator = org.oncraft.replay.save.AutoSaveCoordinator(
                trigger = org.oncraft.replay.save.AutoSaveTrigger(),
                snapshotter = org.oncraft.replay.save.SessionSnapshotter(autoSaveService),
                service = autoSaveService,
                commandLog = commandLog,
                seed = config.gameSeed,
            )

            val sessionCache = SessionCacheStore()

            val marketSlices = MarketSlices(
                markets = registry.market,
                engine = MarketEngine,
                playerEngine = playerEngine,
                eventBus = core.eventBus,
                systemIdResolver = { sessionCache.currentSystemId() }
            )

            // 2a. Гарантировать наличие корабля у игрока.
            // TD-52-ship-dupes: activeShip резолвит ships → ship → ships.first.
            // Раньше проверялось только legacy `ship`, но withShip() его обнуляет,
            // и на каждом запуске создавался новый корабль (ships[] рос).
            val playerShipRef = normalizedPlayer.activeShip ?: run {
                val starter = createStarterShip(registry.template, registry.module, registry.hull)
                val updated = normalizePlayerModules(normalizedPlayer.withShip(starter), registry.module)
                runBlocking { playerEngine.restore(updated) }
                updated.activeShip ?: starter
            }
            val playerShipId = playerShipRef.id

            // 3. Простые инстансы
            val instanceRegistry = org.oncraft.world.engine.InstanceRegistry().apply {
                if (savedInstances.isNotEmpty()) load(savedInstances)
            }
            val systemSpawner = SystemSpawner(
                blueprints = registry.blueprint,
                spawner = domain.blueprintSpawner,
                instances = instanceRegistry,
                hullRegistry = registry.hull,
                moduleRegistry = registry.module,
                templateRegistry = registry.template,
                eventBus = core.eventBus,
            )
            val moduleDurability = playerModuleDurability(playerEngine)
            // TD-154: резолвер instanceId → templateId. ShipInstance не хранит
            // inventory — слот знает только moduleInstanceId, а шаблон лежит
            // в Inventory игрока (ItemInstance.templateId).
            val moduleWeaponResolver = ModuleWeaponResolver(
                moduleRegistry = registry.module,
                instanceTemplateId = { instanceId ->
                    val active = (runBlocking { playerEngine.current() } as? Result.Success)
                        ?.value as? PlayerState.Active
                    active?.inventory?.find(instanceId)?.templateId
                },
                // Сломанный модуль (прочность 0) не стреляет, даже если включён.
                instanceDurability = moduleDurability,
            )

            val dialogueActionApplier = player.dialogueActionApplierFactory(
                playerEngine,
            )

            // 5. sessionLoader — реальный lazy-load систем.
            val systemsDir = config.systemsDir
            val sessionLoader: (String) -> FlightSession? = { systemId: String ->
                sessionCache.get(systemId) ?: run {
                    when (val r = FileSystemMapSource(systemsDir).load(systemId)) {
                        is Result.Success -> {
                            val initial = SystemSession.start(r.value, playerShipRef, eventBus = core.eventBus)
                            val systemSeed = config.gameSeed.xor(systemId.hashCode().toLong())
                            // TD-79b: заполнить ангары только при ПЕРВОМ заходе в систему
                            // (иначе при reload создались бы дубликаты NPC).
                            val hasInstances = instanceRegistry.all().any { inst ->
                                (inst.location is InstanceLocation.InSystem &&
                                    (inst.location as InstanceLocation.InSystem).systemId == systemId) ||
                                    (inst.location is InstanceLocation.InHangar &&
                                        (inst.location as InstanceLocation.InHangar).hangar.systemId == systemId)
                            }
                            if (!hasInstances) {
                                systemSpawner.populateHangars(
                                    map = r.value,
                                    tick = initial.state.tick,
                                    seed = systemSeed,
                                    // Плотность населения — параметр баланса из AppConfig
                                    // (`-Doncraft.npcPerHangar`), а не константа в коде.
                                    npcPerHangar = config.npcPerHangar,
                                )
                            }
                            val populated = systemSpawner.populate(
                                map = r.value,
                                playerShipId = playerShipId,
                                currentState = initial.state,
                                seed = systemSeed,
                            )
                            val session = SystemSession(
                                r.value,
                                playerShipId,
                                populated,
                                initial.time,
                                instanceRegistry,
                                eventBus = core.eventBus,
                                reputationResolver = ReputationResolver(registry.faction),
                                lootRoller = lootRoller,
                                blueprintRegistry = registry.blueprint,
                                // ACTIVITY Фаза 5: тот же журнал, что у слайса и автосейва.
                                commandLog = commandLog,
                                // Материализация прибывших: populate() идёт
                                // только при создании сессии, а система
                                // может быть уже в кеше.
                                systemSpawner = systemSpawner,
                                moduleDurability = moduleDurability,
                            )
                            session.weaponResolver = moduleWeaponResolver
                            session.aiProfileResolver = { factionId ->
                                factionId?.let { registry.faction.get(it)?.aiProfile }
                                    ?.let { registry.aiProfile.get(it) }
                            }
                            session.isHostile = { a, b ->
                                resolveHostility(registry, playerEngine, a, b)
                            }
                            // TD-79b: фабрика корабля NPC при вылете из ангара.
                            session.npcShipFactory = { inst, coords ->
                                // Сид включает instanceId: иначе два корабля,
                                // вылетающие из одного ангара в одной системе,
                                // получали бы одинаковый ролл лута и модулей
                                // — `systemSeed` сам по себе один на систему.
                                val perShipSeed = systemSeed.xor(inst.instanceId.hashCode().toLong())
                                systemSpawner.rebuildShip(inst, coords, kotlin.random.Random(perShipSeed))
                            }
                            sessionCache.put(systemId, session)
                            session as FlightSession
                        }
                        is Result.Failure -> null
                    }
                }
            }
            val transitionMutex = Mutex()
            val locationTransitions = LocationTransitionService(
                galaxy = domain.galaxyEngine,
                transitionMutex = transitionMutex,
                sessionLoader = sessionLoader,
            )
            val interactions = InteractionSession(
                dialogues = domain.dialogueEngine,
                activities = activitySlices,
                actionApplier = dialogueActionApplier,
                players = playerEngine,
                galaxy = domain.galaxyEngine,
                activityRegistry = registry.activity,
                localPlayerId = localPlayerId,
                transitionMutex = transitionMutex,
            )

            // TD-80/3e-1: ReputationEngineAdapter — создаётся после sessionCache.
            // systemStateProvider ищет сессию по systemId из sessionCache.
        val reputationAdapter = ReputationEngineAdapter(
                engine = reputationEngine,
                eventBus = core.eventBus,
                instanceRegistry = instanceRegistry,
                systemStateProvider = { systemId ->
                    sessionCache.get(systemId)?.state
                },
                // Синк в репутацию игрока: без него фракционные штрафы
                // оседали только в relations NPC, и AI не видел вражды.
                playerReputationSink = { factionId, delta ->
                    playerEngine.adjustReputation(factionId, delta)
                    Unit
                },
                // ACTIVITY Фаза 4b: события от имени локального игрока.
                playerId = localPlayerId,
            )

            // TD-119: SocialSessionOrchestrator — оркестратор социальных действий.
            // candidateProvider = default (solo bots). В coop — переопределить.
            val socialOrchestrator = SocialSessionOrchestrator(
                playerEngine = playerEngine,
                eventBus = core.eventBus
            )

            // 6. Агрегатная симуляция систем без игрока (TD-20.7a).
            //
            // Раньше здесь стоял AggregateTicker.NOOP — мир замирал, стоило уйти
            // из системы. Теперь раз в 15 тиков обходятся все системы, кроме
            // активной, через LodManager.
            //
            // Галактика загружается лениво при первом тике: `galaxySource.load()`
            // — suspend, а `SessionSlices.load` уже внутри runBlocking, повторно
            // грузить весь граф на старте дорого.
            val lodManager = org.oncraft.world.engine.LodManager(instanceRegistry)
            val galaxyLazy = lazy {
                runBlocking { content.galaxySource.load() }
                    .let { if (it is Result.Success) it.value else null }
            }
            val aggregateTicker = WorldAggregateTicker(
                registryProvider = { instanceRegistry },
                galaxyProvider = { galaxyLazy.value },
                activeSystemIdProvider = { sessionCache.currentSystemId() },
                lodManagerProvider = { lodManager },
            )
            val runtimeFactory = SystemRuntimeFactory.ROUND_TRIP_NOOP

            return SessionSlices(
                instanceRegistry = instanceRegistry,
                systemSpawner = systemSpawner,
                moduleWeaponResolver = moduleWeaponResolver,
                playerEngine = playerEngine,
                playerShipRef = playerShipRef,
                playerShipId = playerShipId,
                dialogueActionApplier = dialogueActionApplier,
                sessionCache = sessionCache,
                sessionLoader = sessionLoader,
                locationTransitions = locationTransitions,
                interactions = interactions,
                aggregateTicker = aggregateTicker,
                lodManager = lodManager,
                autoSaveCoordinator = autoSaveCoordinator,
                runtimeFactory = runtimeFactory,
                activitySlices = activitySlices,
                quests = quests,
                marketSlices = marketSlices,
                reputationEngine = reputationEngine,
                lootRoller = lootRoller,
                socialOrchestrator = socialOrchestrator,
                reputationAdapter = reputationAdapter,
                reputationDecay = org.oncraft.reputation.engine.ReputationDecay(),
            )
        }

    }

    /**
     * Сохраняет состояние NPC активной системы в реестр при выходе игрока.
     *
     * Вызывать ДО того, как система перестанет быть активной (до выгрузки
     * из кеша). Система берётся из кеша по id, поэтому вызывающему не нужно
     * передавать её самому.
     *
     * @return сколько NPC записано (0 — система не загружена или пуста)
     */
    fun dematerializeSystem(systemId: String): Int {
        val manager = lodManager ?: return 0
        val session = sessionCache.get(systemId) ?: return 0
        val sys = session as? org.oncraft.app.system.SystemSession ?: return 0
        return manager.dematerialize(systemId, sys.state)
    }

    /**
     * Применить затухание репутации по игровым часам.
     *
     * Вызывать перед любой проверкой вражды — иначе AI будет решать по
     * устаревшим числам: игрок «отошёл» от убийства, но репутация не поднялась.
     *
     * @param currentHour игровой час (`GameTime.totalHours`)
     * @return сколько фракций изменило значение
     */
    fun tickReputationDecay(currentHour: Long): Int {
        val decay = reputationDecay ?: return 0
        if (currentHour <= decay.lastDecayHour) return 0

        var changed = 0
        val snapshot = playerEngine.reputationSnapshot()
        for ((factionId, value) in snapshot) {
            val next = decay.tick(value, currentHour)
            if (next != value) {
                playerEngine.setReputation(factionId, next)
                changed++
            }
        }
        decay.markProcessed(currentHour)
        return changed
    }

    override fun close() {
        // Закрываем адаптер и actor при уничтожении сессии.
        // SessionSlices создаётся один раз при старте игры (RootSlices.bootstrap),
        // но если архитектура изменится и сессия будет перезагружаться —
        // адаптер корректно отпишется от EventBus, а actor остановит корутину.
        reputationAdapter?.close()
        activitySlices.close()
    }
}

internal fun playerModuleDurability(playerEngine: PlayerEngine): (String) -> Int? = { instanceId ->
    val active = (runBlocking { playerEngine.current() } as? Result.Success)
        ?.value as? PlayerState.Active
    active?.inventory?.find(instanceId)?.durability
}

/**
 * Вражда между двумя фракциями с учётом репутации игрока.
 *
 * Два источника:
 * 1. **Контент** (JSON фракций, поле `hostileTo`) — базовая матрица.
 * 2. **Репутация игрока** — если одна из сторон — игрок.
 *
 * Почему репутация перевешивает контент для пары «игрок — фракция»:
 * в `pirates.json` стоит `hostileTo: [..., "player"]`, то есть пираты
 * формально враждебны игроку с первой секунды — весь район бросался на
 * игрока после первого выстрела. Теперь атакуют только те, кто реально
 * ненавидит игрока (`reputation <= HOSTILE`).
 *
 * Фракция против фракции остаётся по контенту — репутация игрока
 * на это не влияет.
 */
internal fun resolveHostility(
    registry: org.oncraft.app.slices.registry.RegistrySlices,
    playerEngine: PlayerEngine,
    a: String?,
    b: String?,
): Boolean {
    if (a == null || b == null || a == b) return false

    val contentHostile = registry.faction.isHostile(a, b)
    val playerFaction = "player"
    val other = when {
        a == playerFaction -> b
        b == playerFaction -> a
        else -> null
    }

    // Фракция против фракции — только контент.
    if (other == null) return contentHostile

    // Игрок против фракции — решает репутация.
    val reputation = playerEngine.reputationWith(other) ?: 0
    return ReputationThresholds.isHostile(reputation)
}
