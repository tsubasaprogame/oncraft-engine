package org.oncraft.app

import kotlinx.coroutines.runBlocking
import org.oncraft.app.ai.StubQuestGenerator
import org.oncraft.app.source.FileGalaxySource
import org.oncraft.app.source.FilePlayerSource
import org.oncraft.app.source.FileQuestSource
import org.oncraft.app.source.FileBlueprintSource
import org.oncraft.app.source.FileTemplateSource
import org.oncraft.app.source.FileSystemMapSource
import org.oncraft.app.system.SystemSession
import org.oncraft.ui.cli.FlightSession
import org.oncraft.app.save.sections.PlayerSaveSection
import org.oncraft.app.save.sections.MultiplayerSaveSection
import org.oncraft.app.save.sections.QuestSaveSection
import org.oncraft.app.save.sections.GalaxySaveSection
import org.oncraft.app.save.sections.RngSaveSection
import org.oncraft.core.errors.Result
import org.oncraft.engine.QuestEngine
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.engine.action.SetParameterAction
import org.oncraft.formula.Formula
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestGenerator
import org.oncraft.quest.model.validation.QuestValidator
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.save.model.migrations.V1ToV2Migration
import org.oncraft.save.model.migrations.V2ToV3Migration
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemResolver
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.event.engine.EventBusHolder
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.ui.cli.QuestCli
import java.io.PrintStream
import java.nio.file.Paths
import kotlin.random.Random

/**
 * Main entry point for OnCraft Quest Manager.
 *
 * Assembles the dependency graph:
 *   QuestActionRegistry -> QuestEngine -> QuestCli
 *   FileQuestSource -> QuestSource (via LoadableQuestSource adapter)
 *   SaveRegistry + GameSaveService -> save system
 *   StubQuestGenerator -> QuestGenerator (TODO: replace with real AI)
 */
fun main(args: Array<String>) {
    // Force UTF-8 for Windows console to avoid mojibake in PowerShell
    System.setOut(PrintStream(System.out, true, "UTF-8"))
    System.setErr(PrintStream(System.err, true, "UTF-8"))

    runBlocking {
    // 1. Base directory for quest files
    val baseDir = try {
        Paths.get(args.getOrElse(0) { "quests" })
    } catch (e: Exception) {
        Paths.get("quests")
    }

    // 2. Save directory
    val saveDir = Paths.get("saves")

    // 3. Create one seed for deterministic Random
    val gameSeed = System.currentTimeMillis()
    val gameRandom = Random(gameSeed)

    // 4. Close random in formulaFacade — ONLY place Formula.evaluate is called
    val formulaFacade: (String, FormulaContext) -> Value =
        { expr, ctx -> Formula.evaluate(expr, ctx, gameRandom) }

    // 5. Register actions in the engine
    val registry = QuestActionRegistry().also { reg ->
        reg.register(SetParameterAction("dec_hp", "hp", "hp - 10", formulaFacade))
        reg.register(SetParameterAction("inc_hp", "hp", "hp + 1", formulaFacade))
        reg.register(SetParameterAction("dec_ammo", "ammo", "ammo - 1", formulaFacade))
        reg.register(SetParameterAction("has_key_check", "has_key", "has_key", formulaFacade))
        reg.register(SetParameterAction("take_key", "has_key", "true", formulaFacade))
    }

    // 4. Quest source (loads .qm / .qmm files)
    val questSource = FileQuestSource(
        baseDir = baseDir,
        language = "en",
        validator = QuestValidator(),
        registeredActionIds = registry.allIds()
    )

    // 5. Quest generator stub (TODO: replace with real AI)
    val questGenerator: QuestGenerator = StubQuestGenerator()

    // 8d. Event bus (infrastructure)
    val eventStore = InMemoryEventStore(maxSize = 1000)
    val eventBus = InMemoryEventBus(store = eventStore)
    val eventBusHolder = EventBusHolder(eventBus, eventStore)
    // Optional: debug logging to stderr
    // eventBus.subscribe(org.oncraft.event.engine.LoggingEventListener({ System.err.println(it) }))

    // 7. Quest engine
    val questEngine = QuestEngine(
        loader = object : org.oncraft.engine.loader.QuestLoader {
            override suspend fun load(id: String): Result<Quest> =
                Result.Failure(
                    org.oncraft.core.errors.OnCraftError.SourceError(
                        "Not implemented — quests loaded via FileQuestSource"
                    )
                )
        },
        registry = registry,
        formulaFacade = formulaFacade,
        eventBus = eventBus
    )

    // 7. Player state
    val playerSaveDir = Paths.get("saves")
    val playerSource = FilePlayerSource(playerSaveDir)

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

    // 8. Galaxy (optional — loaded on demand)
    val galaxyDir = Paths.get(
        System.getProperty("oncraft.galaxy.dir") ?: "galaxy"
    )
    val galaxySource = FileGalaxySource(galaxyDir)
    val galaxyEngine = GalaxyEngine(eventBus = eventBus)

    // 8b. Multiplayer (optional — always available)
    val multiplayerEngine = org.oncraft.multiplayer.engine.MultiplayerEngine(
        localPlayerId = "local_player"
    )

    // 8c. Templates (data-driven)
    val templatesDir = Paths.get(
        System.getProperty("oncraft.templates.dir")
            ?: "app/src/main/resources/templates"
    )
    val templateSource = FileTemplateSource(templatesDir)
    val templateRegistry = TemplateRegistry()

    when (val loaded = templateSource.load()) {
        is Result.Success -> loaded.value.forEach { templateRegistry.register(it) }
        is Result.Failure -> {
            System.err.println("Warning: ${loaded.error.message}")
        }
    }

    System.err.println("Loaded ${templateRegistry.size()} templates")

    // 9. Item resolver
    val itemResolver = ItemResolver(templateRegistry)

    // 9a. Blueprints (data-driven entities)
    val blueprintsDir = Paths.get(
        System.getProperty("oncraft.blueprints.dir")
            ?: "content/blueprints"
    )
    val blueprintSource = FileBlueprintSource(blueprintsDir)
    val blueprintRegistry = BlueprintRegistry()

    when (val loaded = blueprintSource.load()) {
        is Result.Success -> loaded.value.forEach { blueprintRegistry.register(it) }
        is Result.Failure -> System.err.println("Warning: ${loaded.error.message}")
    }
    System.err.println("Loaded ${blueprintRegistry.size()} blueprints")

    val blueprintSpawner = BlueprintSpawner(templateRegistry, LootRoller())

    // 9b. Systems directory for flight
    val systemsDir = Paths.get(
        System.getProperty("oncraft.systems.dir")
            ?: "content/systems"
    )

    // 9c. CLI (without save service — attached after registry is built)
    val cli = QuestCli(
        engine = questEngine,
        questSource = questSource,
        galaxyEngine = galaxyEngine,
        galaxySource = galaxySource,
        playerEngine = playerEngine,
        multiplayerEngine = multiplayerEngine,
        templateRegistry = templateRegistry,
        itemResolver = itemResolver,
        eventBusHolder = eventBusHolder,
        blueprintRegistry = blueprintRegistry,
        blueprintSpawner = blueprintSpawner,
        sessionLoader = { systemId: String ->
            when (val r = FileSystemMapSource(systemsDir).load(systemId)) {
                is Result.Success -> SystemSession.start(r.value) as FlightSession
                is Result.Failure -> null
            }
        }
    )

    // 10. Save system — registry + service
    val savesDir = Paths.get("saves")
    val saveRegistry = SaveRegistry().apply {
        register(PlayerSaveSection(playerEngine))
        register(QuestSaveSection(questEngine) { cli.currentQuestFile })
        register(GalaxySaveSection(galaxyEngine) { cli.currentGalaxyFile })
        register(RngSaveSection { gameSeed })
        register(MultiplayerSaveSection(multiplayerEngine))
    }

    val migrationMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    val saveMigrator = SaveMigrator(
        migrations = listOf(
            V1ToV2Migration(migrationMapper),
            V2ToV3Migration(migrationMapper)
        ),
        currentVersion = SaveFormat.CURRENT_VERSION
    )

    val gameSaveService = GameSaveService(
        saveDir = savesDir,
        registry = saveRegistry,
        playerNameProvider = { "Ranger" },
        migrator = saveMigrator
    )

    cli.attachSaveService(gameSaveService)

    // 11. Run
    cli.run()
}
}
