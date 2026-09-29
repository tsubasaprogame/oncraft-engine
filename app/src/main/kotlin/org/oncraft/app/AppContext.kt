package org.oncraft.app

import org.oncraft.faction.model.Faction
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.app.source.FileFactionSource
import org.oncraft.app.source.*
import org.oncraft.app.system.SystemSession
import org.oncraft.app.system.SystemSpawner
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.blueprint.engine.AssetRegistry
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
import org.oncraft.player.model.withBrokenRefs
import org.oncraft.player.model.withShip
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.validation.QuestValidator
import org.oncraft.app.source.FileQuestIndexSource
import org.oncraft.app.source.FileModuleSource
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.app.source.FileAiProfileSource
import org.oncraft.combat.model.AiProfileRegistry
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.engine.rules.QuestCompletedRule
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.session.api.FlightSession
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.content.validator.BlueprintValidator
import org.oncraft.content.validator.ContentSnapshot
import org.oncraft.content.validator.DialogueValidator
import org.oncraft.content.validator.DuplicateIdValidator
import org.oncraft.content.validator.FactionValidator
import org.oncraft.content.validator.FixAction
import org.oncraft.content.validator.MissionValidator
import org.oncraft.content.validator.Severity
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.mission.model.Mission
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
    val moduleSource: FileModuleSource,
    val aiProfileSource: FileAiProfileSource,

    val templateRegistry: TemplateRegistry,
    val factionRegistry: FactionRegistry,
    val blueprintRegistry: BlueprintRegistry,
    val missionRegistry: MissionRegistry,
    val dialogueRegistry: DialogueRegistry,
    val moduleRegistry: ModuleRegistry,
    val aiProfileRegistry: AiProfileRegistry,
    val assetSource: FileAssetDefaultsSource,
    val assetRegistry: AssetRegistry,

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

/**
 * TD-18.3c: build ContentSnapshot from galaxy + registries.
 * Dialogues may be missing (loaded later) -> pass emptySet() for dialogueIds.
 */
private fun buildContentSnapshot(
    galaxy: Galaxy?,
    factionIds: Set<String>,
    missionIds: Set<String>,
    blueprintIds: Set<String>,
    dialogueIds: Set<String>
): ContentSnapshot {
    val systemIds = galaxy?.systems?.keys ?: emptySet()
    val planetIds = galaxy?.systems?.values
        ?.flatMap { it.planets }
        ?.map { it.id }
        ?.toSet()
        ?: emptySet()
    val facilityIds = galaxy?.systems?.values
        ?.flatMap { it.planets }
        ?.flatMap { it.facilities }
        ?.map { it.id }
        ?.toSet()
        ?: emptySet()
    return ContentSnapshot(
        systemIds = systemIds,
        planetIds = planetIds,
        facilityIds = facilityIds,
        factionIds = factionIds,
        missionIds = missionIds,
        blueprintIds = blueprintIds,
        dialogueIds = dialogueIds
    )
}


/**
 * TD-18.3c: validate missions against snapshot.
 * - ERROR + SKIP (giverSystemId broken) -> mission removed.
 * - WARNING + SET_NULL (giverPlanetId/giverFacilityId broken) -> field cleared to "".
 * - Fail-safe: on any unexpected issue, mission kept as-is.
 */
private fun applyMissionFixes(
    missions: List<Mission>,
    snapshot: ContentSnapshot
): List<Mission> {
    if (missions.isEmpty()) return missions
    val report = MissionValidator().validate(missions, snapshot)
    if (report.issues.isEmpty()) return missions

    val skipIds = mutableSetOf<String>()
    val setNullFields = mutableMapOf<String, MutableSet<String>>()

    for (issue in report.issues) {
        val missionId = issue.source.removePrefix("mission:")
        when {
            issue.severity == Severity.ERROR && issue.fix?.action == FixAction.SKIP -> {
                skipIds += missionId
            }
            issue.severity == Severity.WARNING && issue.fix?.action == FixAction.SET_NULL -> {
                setNullFields.getOrPut(missionId) { mutableSetOf() } += issue.fix!!.field
            }
            else -> {
                System.err.println("[ContentValidator] ${issue.severity} ${issue.source}.${issue.field}: ${issue.message}")
            }
        }
    }

    if (skipIds.isNotEmpty()) {
        System.err.println("[ContentValidator] Skipping ${skipIds.size} mission(s) with broken giverSystemId: $skipIds")
    }
    if (setNullFields.isNotEmpty()) {
        System.err.println("[ContentValidator] Clearing broken fields in ${setNullFields.size} mission(s): $setNullFields")
    }

    return missions
        .filter { it.id !in skipIds }
        .map { mission ->
            val fields = setNullFields[mission.id] ?: return@map mission
            var fixed = mission
            if ("giverPlanetId" in fields) fixed = fixed.copy(giverPlanetId = "")
            if ("giverFacilityId" in fields) fixed = fixed.copy(giverFacilityId = "")
            fixed
        }
    }

    /**
     * TD-18.5c.2: validate dialogues against loaded content.
     * ERROR + SKIP -> drop dialogue entirely.
     * WARNING -> log only, keep dialogue.
     */
    private fun applyDialogueFixes(
        dialogues: List<Dialogue>,
        snapshot: ContentSnapshot
    ): List<Dialogue> {
        if (dialogues.isEmpty()) return dialogues
        val report = DialogueValidator().validate(dialogues, snapshot)
        if (report.issues.isEmpty()) return dialogues

        val skipIds = mutableSetOf<String>()
        for (issue in report.issues) {
            when {
                issue.severity == Severity.ERROR &&
                    issue.fix?.action == FixAction.SKIP -> {
                    val dialogueId = issue.source.removePrefix("dialogue:")
                    skipIds += dialogueId
                }
                else -> {
                    System.err.println(
                        "[ContentValidator] ${issue.severity} ${issue.source}.${issue.field}: ${issue.message}"
                    )
                }
            }
        }

        if (skipIds.isNotEmpty()) {
            System.err.println(
                "[ContentValidator] Skipping ${skipIds.size} dialogue(s) with broken refs: $skipIds"
            )
        }

        return dialogues.filter { it.id !in skipIds }
    }

    /**
     * TD-18.5a: validate blueprints against faction ids.
     * Only faction ref checked in v1 (dialogues loaded later).
     * WARNING + SET_NULL for broken faction -> clear to null.
     */
    private fun applyBlueprintFixes(
        blueprints: List<EntityBlueprint>,
        factionIds: Set<String>
    ): List<EntityBlueprint> {
        if (blueprints.isEmpty()) return blueprints
        val snapshot = ContentSnapshot(
            systemIds = emptySet(),
            planetIds = emptySet(),
            facilityIds = emptySet(),
            factionIds = factionIds,
            missionIds = emptySet(),
            blueprintIds = emptySet(),
            dialogueIds = emptySet()
        )
        val report = BlueprintValidator().validate(blueprints, snapshot)
        if (report.issues.isEmpty()) return blueprints

        val setNullFields = mutableMapOf<String, MutableSet<String>>()
        for (issue in report.issues) {
            val bpId = issue.source.removePrefix("blueprint:")
            when {
                issue.severity == Severity.WARNING && issue.fix?.action == FixAction.SET_NULL -> {
                    setNullFields.getOrPut(bpId) { mutableSetOf() } += issue.fix!!.field
                }
                else -> {
                    System.err.println("[ContentValidator] ${issue.severity} ${issue.source}.${issue.field}: ${issue.message}")
                }
            }
        }

        if (setNullFields.isNotEmpty()) {
            System.err.println("[ContentValidator] Clearing broken fields in ${setNullFields.size} blueprint(s): $setNullFields")
        }

        return blueprints.map { bp ->
            val fields = setNullFields[bp.id] ?: return@map bp
            var fixed = bp
            if ("faction" in fields) fixed = fixed.copy(faction = null)
            fixed
        }
    }

    /**
     * TD-18.5b: validate factions against faction ids (hostileTo/alliedTo).
     * WARNING-only. No skip, no fix. Factions are logged and registered as-is.
     * Runtime ignores broken refs (FactionRegistry.get returns null).
     */
    private fun logFactionIssues(
        factions: List<Faction>,
        factionIds: Set<String>
    ) {
        if (factions.isEmpty()) return
        val snapshot = ContentSnapshot(
            systemIds = emptySet(),
            planetIds = emptySet(),
            facilityIds = emptySet(),
            factionIds = factionIds,
            missionIds = emptySet(),
            blueprintIds = emptySet(),
            dialogueIds = emptySet()
        )
        val report = FactionValidator().validate(factions, snapshot)
        for (issue in report.issues) {
            System.err.println(
                "[ContentValidator] ${issue.severity} ${issue.source}.${issue.field}: ${issue.message}"
            )
        }
    }

    /**
     * TD-18.6: validate PlayerState cross-layer references.
     * Broken refs are ADDED TO brokenRefs list, not removed.
     * Format: "mission:<id>", "faction:<id>", "ship_template:<id>", "item_template:<id>".
     * If brokenRefs changed - returns updated state, else original.
     */
    private fun validatePlayerRefs(
        playerState: PlayerState.Active,
        snapshot: ContentSnapshot,
        templateIds: Set<String>
    ): PlayerState.Active {
        val broken = mutableSetOf<String>()

        // Mission refs
        for (active in playerState.missionLog.active) {
            val id = active.mission.id
            if (id !in snapshot.missionIds) broken += "mission:$id"
        }
        for (completed in playerState.missionLog.completed) {
            val id = completed.mission.id
            if (id !in snapshot.missionIds) broken += "mission:$id"
        }
        for (failed in playerState.missionLog.failed) {
            val id = failed.mission.id
            if (id !in snapshot.missionIds) broken += "mission:$id"
        }

        // Reputation refs (faction)
        for (factionId in playerState.reputation.keys) {
            if (factionId !in snapshot.factionIds) broken += "faction:$factionId"
        }

        // Ship template ref
        playerState.activeShip?.let { ship ->
            if (ship.templateId !in templateIds) broken += "ship_template:${ship.templateId}"
        }

        // Inventory template refs
        for (slot in playerState.inventory.slots.values) {
            if (slot.templateId !in templateIds) broken += "item_template:${slot.templateId}"
        }

        val newRefs = broken.sorted()
        val oldRefs = playerState.brokenRefs.sorted()
        if (newRefs == oldRefs) return playerState

        if (newRefs.isNotEmpty()) {
            System.err.println("[ContentValidator] Player has ${newRefs.size} broken ref(s): $newRefs")
        }
        return playerState.withBrokenRefs(newRefs)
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
        // c.10.1: actions для shadow_over_jupiter.qmm
        reg.register(SetParameterAction("dec_hp_15", "hp", "hp - 15", formulaFacade))
        reg.register(SetParameterAction("set_trust", "trust_crass", "true", formulaFacade))
        reg.register(SetParameterAction("set_has_capsules", "has_capsules", "true", formulaFacade))
        reg.register(SetParameterAction("set_told_truth", "told_truth", "true", formulaFacade))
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
    val systemsDir = Paths.get(
        System.getProperty("oncraft.systems.dir") ?: "content/systems"
    )
    val galaxySource = FileGalaxySource(galaxyDir, systemsDir)
    // TD-18.3c: eager-load galaxy for cross-layer validation only.
    // Client (CLI/GUI) loads its own copy via ensureGalaxyLoaded / produceState.
    // TD-4.7c-lite: FileGalaxySource already eager-loads systems.
    // Second eager-load here was redundant.
    val loadedGalaxy: Galaxy? = when (val loaded = galaxySource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("[ContentValidator] Galaxy load failed: ${loaded.error.message}")
            null
        }
    }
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
    logFactionIssues(validFactions, validFactions.map { it.id }.toSet())
    validFactions.forEach { factionRegistry.register(it) }
    System.err.println("Loaded ${factionRegistry.size()} factions")

    // 9. Starter ship
    val playerStateNow = (playerEngine.current() as? Result.Success)?.value
    if (playerStateNow is PlayerState.Active && playerStateNow.activeShip == null) {
        val initialShip = createStarterShip(templateRegistry)
        val updated = playerStateNow.withShip(initialShip)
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
    val validatedBlueprints = applyBlueprintFixes(
        validBlueprints,
        factionIds = validFactions.map { it.id }.toSet()
    )
    validatedBlueprints.forEach { blueprintRegistry.register(it) }
    System.err.println("Loaded ${blueprintRegistry.size()} blueprints")

    // 10.5 Modules
    val modulesDir = Paths.get(
        System.getProperty("oncraft.modules.dir") ?: "content/modules"
    )
    val moduleSource = FileModuleSource(modulesDir)
    val moduleRegistry = ModuleRegistry()
    val loadedModules = when (val loaded = moduleSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validModules = filterDuplicates(loadedModules, { it.id }, "module")
    validModules.forEach { moduleRegistry.register(it) }
    System.err.println("Loaded ${moduleRegistry.size()} modules")

    val blueprintSpawner = BlueprintSpawner(templateRegistry, moduleRegistry, LootRoller())
    val instanceRegistry = InstanceRegistry()
    val systemSpawner = SystemSpawner(blueprintRegistry, blueprintSpawner, instanceRegistry)

        // 10.6 AiProfiles (TD-20.5)
    val aiProfilesDir = Paths.get(
        System.getProperty("oncraft.aiProfiles.dir") ?: "content/ai_profiles"
    )
    val aiProfileSource = FileAiProfileSource(aiProfilesDir)
    val aiProfileRegistry = AiProfileRegistry()
    val loadedAiProfiles = when (val loaded = aiProfileSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    val validAiProfiles = filterDuplicates(loadedAiProfiles, { it.id }, "ai_profile")
    validAiProfiles.forEach { aiProfileRegistry.register(it) }
    System.err.println("Loaded ${aiProfileRegistry.size()} ai profiles")

    // 10.7 Asset defaults
    val assetDefaultsDir = Paths.get(
        System.getProperty("oncraft.assetDefaults.dir")
            ?: "content/blueprints/defaults"
    )
    val assetSource = FileAssetDefaultsSource(assetDefaultsDir)
    val assetRegistry = AssetRegistry()
    val loadedAssetDefaults = when (val loaded = assetSource.load()) {
        is Result.Success -> loaded.value
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
            emptyList()
        }
    }
    loadedAssetDefaults.forEach { d ->
        assetRegistry.register(d.type, d.asset)
    }
    System.err.println("Loaded ${assetRegistry.size()} asset defaults")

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
    val validatedMissions = if (loadedGalaxy != null) {
        val snapshotForMissions = buildContentSnapshot(
            galaxy = loadedGalaxy,
            factionIds = validFactions.map { it.id }.toSet(),
            missionIds = validMissions.map { it.id }.toSet(),
            blueprintIds = validatedBlueprints.map { it.id }.toSet(),
            dialogueIds = emptySet() // dialogues loaded later
        )
        applyMissionFixes(validMissions, snapshotForMissions)
    } else {
        System.err.println("[ContentValidator] Skipping mission validation (galaxy not loaded)")
        validMissions
    }
    validatedMissions.forEach { missionRegistry.register(it) }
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
    val validatedDialogues = if (loadedGalaxy != null) {
        val snapshotForDialogues = buildContentSnapshot(
            galaxy = loadedGalaxy,
            factionIds = validFactions.map { it.id }.toSet(),
            missionIds = validatedMissions.map { it.id }.toSet(),
            blueprintIds = validatedBlueprints.map { it.id }.toSet(),
            dialogueIds = validDialogues.map { it.id }.toSet()
        )
        applyDialogueFixes(validDialogues, snapshotForDialogues)
    } else {
        System.err.println("[ContentValidator] Skipping dialogue validation (galaxy not loaded)")
        validDialogues
    }

    validatedDialogues.forEach { dialogueRegistry.register(it) }
    System.err.println("Loaded ${dialogueRegistry.size()} dialogues")

    // TD-18.6: validate player state refs against loaded content.
    val currentPlayer = (playerEngine.current() as? Result.Success)?.value
    if (currentPlayer is PlayerState.Active) {
        val fullSnapshot = ContentSnapshot(
            systemIds = loadedGalaxy?.systems?.keys ?: emptySet(),
            planetIds = loadedGalaxy?.systems?.values?.flatMap { it.planets }?.map { it.id }?.toSet() ?: emptySet(),
            facilityIds = loadedGalaxy?.systems?.values?.flatMap { it.planets }?.flatMap { it.facilities }?.map { it.id }?.toSet() ?: emptySet(),
            factionIds = validFactions.map { it.id }.toSet(),
            missionIds = validatedMissions.map { it.id }.toSet(),
            blueprintIds = validatedBlueprints.map { it.id }.toSet(),
            dialogueIds = validDialogues.map { it.id }.toSet()
        )
        val templateIds = templateRegistry.all().map { it.id }.toSet()
        val validatedPlayer = validatePlayerRefs(currentPlayer, fullSnapshot, templateIds)
        if (validatedPlayer !== currentPlayer) {
            playerEngine.restore(validatedPlayer)
        }
    }

    val dialogueEngine = DialogueEngine(dialogueRegistry)

    val dialogueActionApplier = PlayerDialogueActionApplier(
        playerEngine = playerEngine,
        missionEngine = missionEngine
    )

    // 14. Player ship ref
    val playerShipRef = (playerEngine.current() as? Result.Success)?.value?.let { s ->
        if (s is PlayerState.Active) s.activeShip else null
    } ?: throw IllegalStateException("Player ship not initialized")

    val playerShipId = playerShipRef.id

    // 15. Session cache
    val sessionCache = mutableMapOf<String, SystemSession>()
    val moduleWeaponResolver = ModuleWeaponResolver(moduleRegistry)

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
                    val session = SystemSession(r.value, playerShipId, populated, initial.time, instanceRegistry)
                    session.weaponResolver = moduleWeaponResolver
                    session.aiProfileResolver = { factionId ->
                        factionId
                            ?.let { factionRegistry.get(it)?.aiProfile }
                            ?.let { aiProfileRegistry.get(it) }
                    }
                    session.isHostile = { a, b -> factionRegistry.isHostile(a, b) }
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
        moduleSource = moduleSource,
        aiProfileSource = aiProfileSource,
        templateRegistry = templateRegistry,
        factionRegistry = factionRegistry,
        blueprintRegistry = blueprintRegistry,
        missionRegistry = missionRegistry,
        dialogueRegistry = dialogueRegistry,
        moduleRegistry = moduleRegistry,
        aiProfileRegistry = aiProfileRegistry,
        assetSource = assetSource,
        assetRegistry = assetRegistry,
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
