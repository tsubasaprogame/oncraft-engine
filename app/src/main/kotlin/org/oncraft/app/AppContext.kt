package org.oncraft.app

import org.oncraft.faction.model.FactionRegistry
import org.oncraft.app.source.FileFactionSource
import org.oncraft.app.source.*
import org.oncraft.app.system.SystemSession
import org.oncraft.app.system.SystemSpawner
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.core.errors.Result
import org.oncraft.engine.QuestEngine
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.action.SetParameterAction
import org.oncraft.event.engine.EventBusHolder
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.QuestStartedEvent
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.formula.Formula
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemResolver
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.engine.MissionRegistry
import org.oncraft.multiplayer.engine.MultiplayerEngine
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.validation.QuestValidator
import org.oncraft.app.source.FileQuestIndexSource
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.engine.rules.QuestCompletedRule
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.ui.cli.FlightSession
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.content.validator.DuplicateIdValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.random.Random

/**
 * Все зависимости приложения. Собирается в createAppContext.
 * Не содержит CLI и SaveService — они создаются отдельно в Main.kt.
 */
class AppContext(
    val baseDir: Path,
    val saveDir: Path,
    val gameSeed: Long,
    val systemsDir: Path,

    val questSource: FileQuestSource,
    val questIndexSource: FileQuestIndexSource,
    val playerSource: FilePlayerSource,
    val galaxySource: FileGalaxySource,
    val templateSource: FileTemplateSource,
    val factionSource: FileFactionSource,
    val blueprintSource: FileBlueprintSource,
    val missionSource: FileMissionSource,
    val dialogueSource: FileDialogueSource,

    val templateRegistry: TemplateRegistry,
    val factionRegistry: FactionRegistry,
    val blueprintRegistry: BlueprintRegistry,
    val missionRegistry: MissionRegistry,
    val dialogueRegistry: DialogueRegistry,

    val eventBus: org.oncraft.event.model.EventBus,
    val eventBusHolder: EventBusHolder,

    val questEngine: QuestEngine,
    val playerEngine: PlayerEngine,
    val galaxyEngine: GalaxyEngine,
    val multiplayerEngine: MultiplayerEngine,
    val missionEngine: MissionEngine,
    val dialogueEngine: DialogueEngine,
    val dialogueActionApplier: PlayerDialogueActionApplier,
    val reputationEngine: ReputationEngine,

    val blueprintSpawner: BlueprintSpawner,
    val instanceRegistry: InstanceRegistry,
    val systemSpawner: SystemSpawner,
    val itemResolver: ItemResolver,

    val playerShipRef: ShipInstance,
    val playerShipId: String,

    val sessionLoader: (String) -> FlightSession?
)

/**
 * TD-18.3b: filter out objects with duplicate ids.
 * If duplicates found - skip ALL objects with that id (no silent Map override).
 * Logs to stderr.
 */
private fun <T> filterDuplicates(
    items: List<T>,
    idExtractor: (T) -> String,
    typeName: String
): List<T> {
    if (items.isEmpty()) return items
    val report = DuplicateIdValidator().validate(items, idExtractor, typeName)
    if (report.errorCount == 0) return items
    val dupIds = report.issues.map { it.value }.toSet()
    System.err.println(
        "[ContentValidator] Skipping ${items.count { idExtractor(it) in dupIds }} $typeName object(s) " +
        "with duplicate id(s): $dupIds"
    )
    return items.filter { idExtractor(it) !in dupIds }
}

suspend fun createAppContext(args: Array<String>): AppContext {
    // 1. Setup
    val baseDir = try {
        val argPath = args.getOrElse(0) { "" }
        if (argPath.isNotBlank()) {
            Paths.get(argPath)
        } else {
            Paths.get(System.getProperty("oncraft.quests.dir") ?: "quests")
        }
    } catch (e: Exception) {
        Paths.get("quests")
    }
    val saveDir = Paths.get(System.getProperty("oncraft.saves.dir") ?: "saves")
    val gameSeed = System.currentTimeMillis()
    val gameRandom = Random(gameSeed)
    val formulaFacade: (String, FormulaContext) -> Value =
        { expr, ctx -> Formula.evaluate(expr, ctx, gameRandom) }

    val actionRegistry = QuestActionRegistry().also { reg ->
        reg.register(SetParameterAction("dec_hp", "hp", "hp - 10", formulaFacade))
        reg.register(SetParameterAction("inc_hp", "hp", "hp + 1", formulaFacade))
        reg.register(SetParameterAction("dec_ammo", "ammo", "ammo - 1", formulaFacade))
        reg.register(SetParameterAction("has_key_check", "has_key", "has_key", formulaFacade))
        reg.register(SetParameterAction("take_key", "has_key", "true", formulaFacade))
        reg.register(SetParameterAction("set_trusts_marcus", "trusts_marcus", "true", formulaFacade))
        reg.register(SetParameterAction("set_knows_truth", "knows_truth", "true", formulaFacade))
        reg.register(SetParameterAction("set_has_container", "has_container", "true", formulaFacade))
        reg.register(SetParameterAction("set_pirate_friendly", "pirate_friendly", "true", formulaFacade))
        reg.register(SetParameterAction("set_marcus_angry", "marcus_angry", "true", formulaFacade))
        reg.register(SetParameterAction("set_colony_saved", "colony_saved", "true", formulaFacade))
    }

    // 2. Sources
    val questSource = FileQuestSource(
        baseDir = baseDir,
        language = "en",
        validator = QuestValidator(),
        registeredActionIds = actionRegistry.allIds()
    )
    val questIndexSource = FileQuestIndexSource(baseDir)

    // 3. EventBus
    val eventStore = InMemoryEventStore(maxSize = 1000)
    val eventBus = InMemoryEventBus(store = eventStore)
    val eventBusHolder = EventBusHolder(eventBus, eventStore)

    // 4. QuestEngine
    val questEngine = QuestEngine(
        loader = object : org.oncraft.engine.loader.QuestLoader {
            override suspend fun load(id: String): Result<Quest> =
                Result.Failure(
                    org.oncraft.core.errors.OnCraftError.SourceError(
                        "Not implemented — quests loaded via FileQuestSource"
                    )
                )
        },
        registry = actionRegistry,
        formulaFacade = formulaFacade,
        eventBus = eventBus
    )

    // 5. PlayerEngine
    val playerSource = FilePlayerSource(saveDir)
    val initialPlayer: PlayerState = when (val loaded = playerSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> PlayerState.Active(
            playerId = "local_player",
            name = "Ranger",
            credits = 1000L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            ship = null,
            version = 0L
        )
    }
    val playerEngine = PlayerEngine("local_player", initialPlayer, eventBus = eventBus)

    // 6. GalaxyEngine
    val galaxyDir = Paths.get(System.getProperty("oncraft.galaxy.dir") ?: "galaxy")
    val galaxySource = FileGalaxySource(galaxyDir)
    val galaxyEngine = GalaxyEngine(eventBus = eventBus)

    // 7. MultiplayerEngine
    val multiplayerEngine = MultiplayerEngine(localPlayerId = "local_player")

    // 8. Templates
    val templatesDir = Paths.get(
        System.getProperty("oncraft.templates.dir")
            ?: "app/src/main/resources/templates"
    )
    val templateSource = FileTemplateSource(templatesDir)
    val templateRegistry = TemplateRegistry()
    val loadedTemplates = when (val loaded = templateSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validTemplates = filterDuplicates(loadedTemplates, { it.id }, "template")
    validTemplates.forEach { templateRegistry.register(it) }
    System.err.println("Loaded ${templateRegistry.size()} templates")

    // 8b. Factions (data-driven)
    val factionsDir = Paths.get(
        System.getProperty("oncraft.factions.dir") ?: "content/factions"
    )
    val factionSource = FileFactionSource(factionsDir)
    val factionRegistry = FactionRegistry()
    val loadedFactions = when (val loaded = factionSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validFactions = filterDuplicates(loadedFactions, { it.id }, "faction")
    validFactions.forEach { factionRegistry.register(it) }
    System.err.println("Loaded ${factionRegistry.size()} factions")

    // 9. Starter ship
    val playerStateNow = (playerEngine.current() as? Result.Success)?.value
    if (playerStateNow is PlayerState.Active && playerStateNow.ship == null) {
        val initialShip = createStarterShip(templateRegistry)
        val updated = playerStateNow.copy(
            ship = initialShip,
            version = playerStateNow.version + 1
        )
        playerEngine.restore(updated)
    }

    val itemResolver = ItemResolver(templateRegistry)

    // 10. Blueprints
    val blueprintsDir = Paths.get(
        System.getProperty("oncraft.blueprints.dir") ?: "content/blueprints"
    )
    val blueprintSource = FileBlueprintSource(blueprintsDir)
    val blueprintRegistry = BlueprintRegistry()
    val loadedBlueprints = when (val loaded = blueprintSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validBlueprints = filterDuplicates(loadedBlueprints, { it.id }, "blueprint")
    validBlueprints.forEach { blueprintRegistry.register(it) }
    System.err.println("Loaded ${blueprintRegistry.size()} blueprints")

    val blueprintSpawner = BlueprintSpawner(templateRegistry, LootRoller())
    val instanceRegistry = InstanceRegistry()
    val systemSpawner = SystemSpawner(blueprintRegistry, blueprintSpawner, instanceRegistry)

    // 11. Missions
    val missionsDir = Paths.get(
        System.getProperty("oncraft.missions.dir") ?: "content/missions"
    )
    val missionSource = FileMissionSource(missionsDir)
    val missionRegistry = MissionRegistry()
    val loadedMissions = when (val loaded = missionSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validMissions = filterDuplicates(loadedMissions, { it.id }, "mission")
    validMissions.forEach { missionRegistry.register(it) }
    System.err.println("Loaded ${missionRegistry.size()} missions")

    val missionEngine = MissionEngine(missionRegistry)
    val playerStateForMissions = (playerEngine.current() as? Result.Success)?.value
    if (playerStateForMissions is PlayerState.Active) {
        missionEngine.restore(playerStateForMissions.missionLog)
    }
    eventBus.subscribe { event -> missionEngine.progress(event) }

    // 12. Reputation
    val reputationScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val reputationEngine = ReputationEngine()
    val questFactions = mutableMapOf<String, String>()

    eventBus.subscribe { event ->
        if (event is QuestStartedEvent) {
            val q = questEngine.currentQuestSync()
            if (q != null) {
                questFactions[event.questId] = q.factionId ?: ""
            }
        }
    }

    reputationEngine.register(
        QuestCompletedRule(
            factionBonus = 20,
            factionIdProvider = { questId -> questFactions[questId]?.takeIf { it.isNotBlank() } }
        )
    )

    eventBus.subscribe { event ->
        reputationScope.launch {
            val playerState = (playerEngine.current() as? Result.Success)?.value
            if (playerState is PlayerState.Active) {
                val context = org.oncraft.reputation.model.ReputationContext(
                    currentReputation = playerState.reputation,
                    currentTick = 0L,
                    playerId = playerState.playerId,
                    playerFactionId = null
                )
                val deltas = reputationEngine.process(event, context)
                deltas.forEach { delta ->
                    delta.changes.forEach { (factionId, d) ->
                        playerEngine.addReputation(factionId, d)
                    }
                }
            }
        }
    }

    // 13. Dialogues
    val dialoguesDir = Paths.get(
        System.getProperty("oncraft.dialogues.dir") ?: "content/dialogues"
    )
    val dialogueSource = FileDialogueSource(dialoguesDir)
    val dialogueRegistry = DialogueRegistry()
    val loadedDialogues = when (val loaded = dialogueSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validDialogues = filterDuplicates(loadedDialogues, { it.id }, "dialogue")
    validDialogues.forEach { dialogueRegistry.register(it) }
    System.err.println("Loaded ${dialogueRegistry.size()} dialogues")

    val dialogueEngine = DialogueEngine(dialogueRegistry)

    val dialogueActionApplier = PlayerDialogueActionApplier(
        playerEngine = playerEngine,
        missionEngine = missionEngine
    )

    // 14. Systems dir + player ship ref
    val systemsDir = Paths.get(
        System.getProperty("oncraft.systems.dir") ?: "content/systems"
    )
    val playerShipRef = (playerEngine.current() as? Result.Success)?.value?.let { s ->
        if (s is PlayerState.Active) s.ship else null
    } ?: throw IllegalStateException("Player ship not initialized")

    val playerShipId = playerShipRef.id

    // 15. Session cache
    val sessionCache = mutableMapOf<String, SystemSession>()

    // 16. Session loader
    val sessionLoader: (String) -> FlightSession? = { systemId: String ->
        sessionCache[systemId] ?: run {
            when (val r = FileSystemMapSource(systemsDir).load(systemId)) {
                is Result.Success -> {
                    val initial = SystemSession.start(r.value, playerShipRef)
                    val systemSeed = gameSeed.xor(systemId.hashCode().toLong())
                    val populated = systemSpawner.populate(
                        map = r.value,
                        playerShipId = playerShipId,
                        currentState = initial.state,
                        seed = systemSeed
                    )
                    val session = SystemSession(r.value, playerShipId, populated, initial.time)
                    sessionCache[systemId] = session
                    session as FlightSession
                }
                is Result.Failure -> null
            }
        }
    }

    return AppContext(
        baseDir = baseDir,
        saveDir = saveDir,
        gameSeed = gameSeed,
        systemsDir = systemsDir,
        questSource = questSource,
        questIndexSource = questIndexSource,
        playerSource = playerSource,
        galaxySource = galaxySource,
        templateSource = templateSource,
        factionSource = factionSource,
        blueprintSource = blueprintSource,
        missionSource = missionSource,
        dialogueSource = dialogueSource,
        templateRegistry = templateRegistry,
        factionRegistry = factionRegistry,
        blueprintRegistry = blueprintRegistry,
        missionRegistry = missionRegistry,
        dialogueRegistry = dialogueRegistry,
        eventBus = eventBus,
        eventBusHolder = eventBusHolder,
        questEngine = questEngine,
        playerEngine = playerEngine,
        galaxyEngine = galaxyEngine,
        multiplayerEngine = multiplayerEngine,
        missionEngine = missionEngine,
        dialogueEngine = dialogueEngine,
        dialogueActionApplier = dialogueActionApplier,
        reputationEngine = reputationEngine,
        blueprintSpawner = blueprintSpawner,
        instanceRegistry = instanceRegistry,
        systemSpawner = systemSpawner,
        itemResolver = itemResolver,
        playerShipRef = playerShipRef,
        playerShipId = playerShipId,
        sessionLoader = sessionLoader
    )
}
