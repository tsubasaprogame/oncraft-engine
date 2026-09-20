package org.oncraft.ui.cli

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.grid.model.GridNavigator
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.Facility
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxySource
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.galaxy.model.Planet
import org.oncraft.galaxy.model.Route
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestEngineAPI
import org.oncraft.quest.model.QuestSource
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.Transition
import org.oncraft.ui.cli.command.Command
import org.oncraft.ui.cli.command.CommandParser
import org.oncraft.ui.cli.output.QuestRenderer
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.ShipInSpace
import org.oncraft.tick.model.TimeScale
import org.oncraft.ui.cli.render.AnsiRenderer
import org.oncraft.ui.cli.render.GalaxyRenderer
import org.oncraft.ui.cli.render.SystemMapRenderer
import org.oncraft.ui.cli.render.StyledText
import org.oncraft.ui.cli.render.Style
import org.oncraft.i18n.Messages
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.player.engine.PlayerEngineAPI
import org.oncraft.player.model.*
import org.oncraft.multiplayer.engine.MultiplayerEngineAPI
import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef
import org.oncraft.multiplayer.model.GameMode
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.event.engine.EventBusHolder
import org.oncraft.item.model.ItemResolver
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.engine.MissionRegistry
import org.oncraft.mission.model.Mission
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.dialogue.engine.DialogueContext
import org.oncraft.dialogue.engine.DialogueSession
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.mission.model.MissionLog
import org.oncraft.save.model.GameSaveService
import org.oncraft.player.model.PlayerSource
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.io.BufferedReader
import java.io.InputStreamReader
import org.jline.reader.EndOfFileException
import org.jline.reader.LineReader
import org.jline.reader.LineReaderBuilder
import org.jline.reader.UserInterruptException
import org.jline.terminal.Terminal
import org.jline.terminal.TerminalBuilder
import org.jline.terminal.Terminal.TYPE_DUMB

/**
 * Main CLI loop for the quest game.
 *
 * Integrates JLine for interactive input, QuestEngineAPI for game logic,
 * QuestSource for loading quests, and GameSaveService for persistence.
 */
class QuestCli(
    private val engine: QuestEngineAPI,
    private val questSource: QuestSource,
    private var gameSaveService: GameSaveService? = null,
    private val galaxyEngine: GalaxyEngineAPI? = null,
    private val galaxySource: GalaxySource? = null,
    private val playerEngine: PlayerEngineAPI? = null,
    private val multiplayerEngine: MultiplayerEngineAPI? = null,
    private val templateRegistry: TemplateRegistry? = null,
    private val itemResolver: ItemResolver? = null,
    private val eventBusHolder: EventBusHolder? = null,
    private val blueprintRegistry: BlueprintRegistry? = null,
    private val blueprintSpawner: BlueprintSpawner? = null,
    val missionEngine: MissionEngine? = null,
    val missionRegistry: MissionRegistry? = null,
    val dialogueEngine: DialogueEngine? = null,
    val dialogueRegistry: DialogueRegistry? = null,
    val dialogueActionApplier: org.oncraft.dialogue.engine.DialogueActionApplier? = null,
    val playerSource: PlayerSource? = null,
    private val factionRegistry: FactionRegistry? = null,
    private val renderer: QuestRenderer = QuestRenderer,
    private val sessionLoader: ((String) -> FlightSession?)? = null
) {

    private var currentLocale: String = "en"
    private var messages: Messages = MessagesRegistry.forLocale(currentLocale)

    var currentQuestFile: String? = null
        private set

    var currentGalaxyFile: String? = null
        private set

    fun attachSaveService(service: GameSaveService) {
        this.gameSaveService = service
    }

    private val jsonMapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private var lastAvailableTransitions: List<Transition> = emptyList()
    private var lastAvailableMissions: List<Mission> = emptyList()
    private var currentQuest: Quest? = null
    private var currentGalaxy: Galaxy? = null
    private var systemSession: FlightSession? = null

    /**
     * Runs the interactive CLI loop.
     * Uses JLine Terminal for input, with proper cleanup on exit.
     * Falls back to BufferedReader if JLine terminal is dumb or creation fails.
     */
    suspend fun run() {
        val terminal: Terminal? = try {
            TerminalBuilder.builder().build()
        } catch (e: Exception) {
            null
        }

        if (terminal != null && terminal.type != Terminal.TYPE_DUMB) {
            try {
                runWithJLine(terminal)
            } finally {
                terminal.close()
            }
        } else {
            terminal?.close()
            runWithBufferedReader()
        }
    }

    private suspend fun runWithJLine(terminal: Terminal) {
        val reader = LineReaderBuilder.builder()
            .terminal(terminal)
            .appName("oncraft")
            .build()

        terminal.writer().println(messages.get("cli.welcome"))
        terminal.writer().println(messages.get("cli.welcome.title"))
        terminal.writer().println(messages.get("cli.welcome"))
        terminal.writer().println()
        terminal.writer().println(messages.get("cli.welcome.hint"))
        terminal.writer().println()

        while (true) {
            terminal.writer().print("> ")
            terminal.writer().flush()

            val line: String
            try {
                line = reader.readLine()
            } catch (e: EndOfFileException) {
                break
            } catch (e: UserInterruptException) {
                break
            }
            if (line.isNullOrBlank()) continue
            val command = CommandParser.parse(line)

            try {
                handleCommand(command)
            } catch (e: QuitException) {
                break
            } catch (e: Exception) {
                terminal.writer().println("  ERROR: ${e.message}")
            }
        }
        terminal.writer().println()
    }

    private suspend fun runWithBufferedReader() {
        val reader = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
        println(messages.get("cli.welcome"))
        println(messages.get("cli.welcome.title"))
        println(messages.get("cli.welcome"))
        println()
        println(messages.get("cli.welcome.hint"))
        println()

        while (true) {
            print("> ")
            System.out.flush()
            val line = reader.readLine()
            if (line == null) break
            if (line.isBlank()) continue
            val command = CommandParser.parse(line)

            try {
                handleCommand(command)
            } catch (e: QuitException) {
                break
            } catch (e: Exception) {
                println(messages.get("cli.error", e.message ?: ""))
            }
        }
        println()
    }

    /**
     * Handles a parsed command and renders the result.
     */
    private suspend fun handleCommand(command: Command) {
        when (command) {
            is Command.Start -> handleStart(command.fileName)
            is Command.Choose -> handleChoose(command.transitionId)
            Command.Status -> handleStatus()
            Command.Transitions -> handleTransitions()
            is Command.Save -> handleSave(command.slot)
            is Command.Load -> handleLoad(command.slot)
            Command.Help -> handleHelp()
            Command.Quit -> handleQuit()
            is Command.Unknown -> {
                println(messages.get("cli.unknown_command", command.raw))
            }
            // Galaxy commands
            Command.Map -> handleMap()
            is Command.Goto -> handleGoto(command.target)
            Command.System -> handleSystem()
            is Command.Land -> handleLand(command.target)
            Command.TakeOff -> handleTakeOff()
            is Command.Visit -> handleVisit(command.target)
            Command.Leave -> handleLeave()
            Command.ExitContext -> handleExitContext()
            Command.PlayerInfo -> handlePlayerInfo()
            is Command.Lang -> handleLang(command.code)
            // Multiplayer commands
            is Command.Mode -> handleMode(command.mode)
            Command.Players -> handlePlayers()
            Command.Turn -> handleTurn()
            Command.EndTurn -> handleEndTurn()
            Command.WhoAmI -> handleWhoAmI()
            Command.Initiative -> handleInitiative()
            Command.Templates -> handleTemplates()
            is Command.Events -> handleEvents(command.limit)
            Command.Blueprints -> handleBlueprints()
            // Mission commands
            is Command.Missions -> handleMissions()
            is Command.Take -> handleTake(command.missionId)
            Command.QuestLog -> handleQuestLog()
            is Command.CompleteMission -> handleCompleteMission(command.missionId)
            // Flight commands
            is Command.Thrust -> handleThrust(command.amount)
            is Command.Turning -> handleTurn(command.direction, command.amount)
            is Command.TurnDegrees -> handleTurnDegrees(command.degrees)
            is Command.Autopilot -> handleAutopilot(command.targetId)
            is Command.Tick -> handleTick(command.count)
            is Command.Speed -> handleSpeed(command.scale)
            is Command.EnterSystem -> handleEnterSystem(command.systemId)
            // Dialogue commands
            is Command.Dialogue -> handleDialogue(command.dialogueId, command.npcId)
            is Command.DialogueSelect -> handleDialogueSelect(command.choiceId)
        }
    }

    // ---- Quest handlers (unchanged) ----

    @Suppress("UNCHECKED_CAST")
    private suspend fun handleStart(fileName: String) {
        val loadResult: Result<Quest> = when (questSource) {
            is LoadableQuestSource -> (questSource as LoadableQuestSource).load(fileName)
            else -> Result.Failure(
                org.oncraft.core.errors.OnCraftError.SourceError(
                    "Quest source does not support file loading"
                )
            )
        }

        when (loadResult) {
            is Result.Success -> {
                val quest = loadResult.value
                currentQuest = quest
                currentQuestFile = fileName
                when (val startResult = engine.start(quest)) {
                    is Result.Success -> {
                        val state = startResult.value as QuestState
                        val transitions = engine.availableTransitions().getOrNull() ?: emptyList()
                        lastAvailableTransitions = transitions
                        println(renderer.renderLocation(quest, state, transitions, messages))
                        savePlayerState()
                    }
                    is Result.Failure -> {
                        println(renderer.renderError(startResult.error, messages))
                    }
                }
            }
            is Result.Failure -> {
                println(renderer.renderError(loadResult.error, messages))
            }
        }
    }

    private suspend fun handleChoose(input: String) {
        val currentResult: Result<QuestState> = engine.current()
        if (currentResult is Result.Failure) {
            println(renderer.renderError(currentResult.error, messages))
            return
        }

        val state: QuestState = currentResult.getOrNull() ?: return
        val transitions = lastAvailableTransitions

        // Try to parse as numeric index
        val chosen = input.toIntOrNull()
        if (chosen != null) {
            if (chosen < 1 || chosen > transitions.size) {
                println("  Ошибка: индекс $chosen вне диапазона (1..${transitions.size})")
                return
            }
            val transition = transitions[chosen - 1]
            doChoose(transition.id)
        } else {
            doChoose(input)
        }
    }

    private suspend fun doChoose(transitionId: String) {
        when (val result = engine.choose(transitionId)) {
            is Result.Success -> {
                val newState = result.value as QuestState
                val quest = currentQuest ?: engine.currentQuest().getOrNull()
                if (quest != null) {
                    val nextTransitions = engine.availableTransitions().getOrNull() ?: emptyList()
                    lastAvailableTransitions = nextTransitions
                    println(renderer.renderLocation(quest, newState, nextTransitions, messages))
                    savePlayerState()
                } else {
                    println("  Переход выполнен, но квест не найден.")
                }
            }
            is Result.Failure -> {
                println(renderer.renderError(result.error, messages))
            }
        }
    }

    private suspend fun handleStatus() {
        when (val result = engine.current()) {
            is Result.Success -> {
                println(renderer.renderStatus(result.value as QuestState, messages))
            }
            is Result.Failure -> {
                println(renderer.renderError(result.error, messages))
            }
        }
    }

    private suspend fun handleTransitions() {
        when (val result = engine.availableTransitions()) {
            is Result.Success -> {
                lastAvailableTransitions = result.value
                println(renderer.renderTransitions(result.value, messages))
            }
            is Result.Failure -> {
                println(renderer.renderError(result.error, messages))
            }
        }
    }

    private suspend fun handleSave(slot: String) {
        val svc = gameSaveService ?: run {
            println(AnsiRenderer.render(StyledText.error("Save service not available")))
            return
        }
        when (val result = svc.save(slot)) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(messages.get("cli.saved", result.value))))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: messages.get("cli.saved"))))
            }
        }
    }

    private suspend fun handleLoad(slot: String) {
        val svc = gameSaveService ?: run {
            println(AnsiRenderer.render(StyledText.error("Save service not available")))
            return
        }
        val save = when (val r = svc.load(slot)) {
            is Result.Success -> r.value
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(r.error.message ?: "load failed")))
                return
            }
        }

        // 1. Player
        val playerNode = save.sections["player"]
        if (playerNode != null && playerEngine != null && !playerNode.isNull) {
            try {
                val playerState = jsonMapper.treeToValue(playerNode, PlayerState::class.java)
                playerEngine.restore(playerState)
                // Restore locale from PlayerState
                val loadedLocale = (playerEngine.current() as? Result.Success)?.value?.let { ps ->
                    if (ps is PlayerState.Active) ps.locale else null
                }
                if (loadedLocale != null && loadedLocale != currentLocale) {
                    currentLocale = loadedLocale
                    messages = MessagesRegistry.forLocale(loadedLocale)
                }
            } catch (e: Exception) {
                println(AnsiRenderer.render(StyledText.warning("Player restore failed: ${e.message}")))
            }
        }

        // 2. Galaxy
        val galaxyNode = save.sections["galaxy"]
        if (galaxyNode != null && galaxyEngine != null && galaxySource != null && !galaxyNode.isNull) {
            try {
                val galaxyIdText = galaxyNode.get("galaxyId")?.takeIf { !it.isNull }?.asText()
                val stateNode = galaxyNode.get("state")?.takeIf { !it.isNull }
                if (galaxyIdText != null && stateNode != null) {
                    val galaxy = when (val g = galaxySource.load()) {
                        is Result.Success -> g.value
                        is Result.Failure -> null
                    }
                    if (galaxy != null) {
                        currentGalaxyFile = galaxyIdText
                        val galaxyState = jsonMapper.treeToValue(stateNode, GalaxyState::class.java)
                        galaxyEngine.restore(galaxy, galaxyState)
                    }
                }
            } catch (e: Exception) {
                println(AnsiRenderer.render(StyledText.warning("Galaxy restore failed: ${e.message}")))
            }
        }

        // 3. Quest
        val questNode = save.sections["quest"]
        val loadable = questSource as? LoadableQuestSource
        if (questNode != null && loadable != null && !questNode.isNull) {
            try {
                val questFileName = questNode.get("questId")?.takeIf { !it.isNull }?.asText()
                val stateNode = questNode.get("state")?.takeIf { !it.isNull }
                if (questFileName != null && stateNode != null) {
                    val quest = when (val q = loadable.load(questFileName)) {
                        is Result.Success -> q.value
                        is Result.Failure -> null
                    }
                    if (quest != null) {
                        currentQuestFile = questFileName
                        val questState = jsonMapper.treeToValue(stateNode, QuestState::class.java)
                        engine.restore(quest, questState)
                    }
                }
            } catch (e: Exception) {
                println(AnsiRenderer.render(StyledText.warning(messages.get("cli.quest_restore_failed", e.message ?: "unknown"))))
            }
        }

        println(AnsiRenderer.render(StyledText.success(messages.get("cli.loaded", slot))))
    }

    // ---- Galaxy handlers ----

    private suspend fun ensureGalaxyLoaded(): Boolean {
        if (currentGalaxy != null) return true

        val ge = galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[ensureGalaxy] GalaxyEngine not available"
            )))
            return false
        }
        val gs = galaxySource ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[ensureGalaxy] GalaxySource not available"
            )))
            return false
        }

        when (val loaded = gs.load()) {
            is Result.Success -> {
                val galaxy = loaded.value
                currentGalaxy = galaxy
                currentGalaxyFile = "milky_way.json"
                ge.start(galaxy)
                return true
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(loaded.error.message ?: "load failed")))
                return false
            }
        }
    }

    private suspend fun handleMap() {
        val ge = galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.galaxy_engine_not_available"))))
            return
        }
        if (!ensureGalaxyLoaded()) return
        val galaxy = currentGalaxy ?: return
        when (val state = ge.current()) {
            is Result.Success -> {
                println(AnsiRenderer.render(GalaxyRenderer.renderMap(galaxy, state.value, messages)))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(state.error.message ?: "")))
            }
        }
    }

    private suspend fun handleGoto(target: String) {
        val ge = galaxyEngine ?: return
        val galaxy = currentGalaxy ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.galaxy_not_loaded"))))
            return
        }
        val route = resolveRoute(galaxy, ge, target) ?: return
        when (val result = ge.travel(route.id)) {
            is Result.Success -> {
                val toSystem = galaxy.systems[route.toSystemId]?.name ?: route.toSystemId
                currentGalaxyFile = "milky_way.json"
                println(AnsiRenderer.render(StyledText.success(messages.get("cli.jump_success", toSystem, result.value.fuel))))
                savePlayerState()
                handleSystem()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    private suspend fun resolveRoute(galaxy: Galaxy, ge: GalaxyEngineAPI, target: String): Route? {
        val routes = (ge.availableRoutes() as? Result.Success)?.value ?: emptyList()
        val n = target.toIntOrNull()
        if (n != null) {
            if (n < 1 || n > routes.size) {
                println(AnsiRenderer.render(StyledText.error(messages.get("cli.route_index_out_of_range", n, routes.size))))
                return null
            }
            return routes[n - 1]
        }
        // Try by targetSystemId first, then by routeId
        val bySystem = routes.find { it.toSystemId == target }
        val byId = routes.find { it.id == target }
        val route = bySystem ?: byId
        if (route == null) {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.route_not_found", target))))
            return null
        }
        return route
    }

    private suspend fun handleSystem() {
        val session = systemSession
        if (session != null) {
            showSystemState(session)
            return
        }
        val ge = galaxyEngine ?: return
        val galaxy = currentGalaxy ?: return
        val state = (ge.current() as? Result.Success)?.value ?: return
        val system = (ge.currentSystem() as? Result.Success)?.value ?: return
        val planet = (ge.currentPlanet() as? Result.Success)?.value

        val rendered = if (planet != null) {
            GalaxyRenderer.renderPlanet(planet, system, state, messages)
        } else {
            val routes = (ge.availableRoutes() as? Result.Success)?.value ?: emptyList()
            GalaxyRenderer.renderSystem(galaxy, state, system, routes, messages)
        }
        println(AnsiRenderer.render(rendered))
    }

    private suspend fun handleLand(target: String) {
        val ge = galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] GalaxyEngine not available — use 'map' first"
            )))
            return
        }
        val galaxy = currentGalaxy ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] Galaxy not loaded — use 'map' first"
            )))
            return
        }
        val state = (ge.current() as? Result.Success)?.value ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] GalaxyEngine has no active state — use 'map' first"
            )))
            return
        }
        val system = galaxy.systems[state.currentSystemId] ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[land] System '${state.currentSystemId}' not found in galaxy"
            )))
            return
        }
        val n = target.toIntOrNull()
        // ВРЕМЕННАЯ посадка на луны (CLI-only).
        // TODO: перенести в galaxy-model при рефакторинге CLI (moons в System).
        val flightSession = systemSession
        if (n == null && flightSession != null && flightSession.map.findMoon(target) != null) {
            val moon = flightSession.map.findMoon(target)!!
            val parent = flightSession.map.findPlanet(moon.parentPlanetId)
            if (!flightSession.canLand(target)) {
                println(AnsiRenderer.render(StyledText.error(
                    "Too far to land on ${moon.moonId} — use 'autopilot ${moon.moonId}' first"
                )))
                return
            }
            val moonState = (state as? org.oncraft.galaxy.model.GalaxyState.Active)?.copy(
                currentPlanetId = target,
                currentFacilityId = null
            ) ?: run {
                println(AnsiRenderer.render(StyledText.error("Cannot restore galaxy state")))
                return
            }
            when (ge.restore(galaxy, moonState)) {
                is Result.Success -> {
                    println(AnsiRenderer.render(StyledText.success(
                        "Landed on ${moon.moonId} (moon of ${parent?.planetId ?: "?"})"
                    )))
                    println(AnsiRenderer.render(StyledText.warning(
                        "No facilities here. Use 'takeoff' to return to space."
                    )))
                    savePlayerState()
                }
                is Result.Failure -> {
                    println(AnsiRenderer.render(StyledText.error(
                        "Landing failed: ${(ge.restore(galaxy, moonState) as? Result.Failure)?.error?.message ?: ""}"
                    )))
                }
            }
            return
        }
        val planet = if (n != null) {
            if (n < 1 || n > system.planets.size) {
                println(AnsiRenderer.render(StyledText.error(messages.get("cli.route_index_out_of_range", n, system.planets.size))))
                return
            }
            system.planets[n - 1]
        } else {
            system.planets.find { it.id == target } ?: run {
                println(AnsiRenderer.render(StyledText.error(messages.get("cli.planet_not_found", target))))
                return
            }
        }
        when (val result = ge.land(planet.id)) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(messages.get("cli.landing_success", planet.name))))
                savePlayerState()
                handleSystem()
                showMissionHint()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    private suspend fun handleTakeOff() {
        val ge = galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.not_in_space"))))
            return
        }
        val state = (ge.current() as? Result.Success)?.value
        if (state == null) {
            println(AnsiRenderer.render(StyledText.error(
                "[takeoff] GalaxyEngine has no active state — use 'map' first"
            )))
            return
        }
        if (state.currentPlanetId == null) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.not_in_space"))))
            return
        }
        when (val result = ge.takeOff()) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(messages.get("cli.takeoff_success"))))
                savePlayerState()
                handleSystem()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    private suspend fun handleVisit(target: String) {
        val ge = galaxyEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(
                "[visit] GalaxyEngine not available — use 'map' first"
            )))
            return
        }
        val planet = (ge.currentPlanet() as? Result.Success)?.value ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.not_on_planet"))))
            return
        }
        val n = target.toIntOrNull()
        val facility = if (n != null) {
            if (n < 1 || n > planet.facilities.size) {
                println(AnsiRenderer.render(StyledText.error(messages.get("cli.route_index_out_of_range", n, planet.facilities.size))))
                return
            }
            planet.facilities[n - 1]
        } else {
            planet.facilities.find { it.id == target } ?: run {
                println(AnsiRenderer.render(StyledText.error(messages.get("cli.facility_not_found", target))))
                return
            }
        }
        when (val result = ge.enterFacility(facility.id)) {
            is Result.Success -> {
                println(AnsiRenderer.render(GalaxyRenderer.renderFacility(facility, planet, messages)))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    private suspend fun handleLeave() {
        val ge = galaxyEngine
        val currentFacility = ge?.let {
            (it.current() as? Result.Success)?.value?.currentFacilityId
        }

        if (currentFacility == null) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.not_in_facility"))))
            return
        }

        when (val result = ge.exitFacility()) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(messages.get("cli.return_to_planet"))))
                handleSystem()
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "")))
            }
        }
    }

    private suspend fun handleExitContext() {
        val ge = galaxyEngine ?: return
        val state = (ge.current() as? Result.Success)?.value
        when {
            state?.currentFacilityId != null -> handleLeave()
            state?.currentPlanetId != null -> handleTakeOff()
            else -> {
                println(AnsiRenderer.render(StyledText.success(messages.get("cli.goodbye"))))
                throw QuitException()
            }
        }
    }

    // ---- Flight handlers ----

    private fun requireSession(): FlightSession? {
        val s = systemSession
        if (s == null) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.no_system_session"))))
        }
        return s
    }

    private suspend fun handleThrust(amount: Double) {
        val session = requireSession() ?: return
        val ship = session.playerShip() ?: return
        val clamped = amount.coerceIn(0.0, 1.0)
        val cmd = ShipCommand(thrust = clamped, turn = 0.0)
        session.applyCommand(cmd)
        println(AnsiRenderer.render(StyledText.success(
            messages.get("cli.thrust_applied", clamped)
        )))
    }

    private suspend fun handleTurn(direction: String, amount: Double) {
        val session = requireSession() ?: return
        val turnAmount = if (direction == "left") -amount else amount
        val cmd = ShipCommand(thrust = 0.0, turn = turnAmount)
        session.applyCommand(cmd)
        println(AnsiRenderer.render(StyledText.success(
            messages.get("cli.turn_applied", direction, amount)
        )))
    }

    private suspend fun handleTurnDegrees(degrees: Double) {
        val session = requireSession() ?: return
        val ship = session.playerShip() ?: return

        val currentDeg = Math.toDegrees(ship.heading)
        var diff = degrees - currentDeg
        while (diff > 180.0) diff -= 360.0
        while (diff < -180.0) diff += 360.0

        val maxPerStep = 22.5  // PI/8
        val sign = if (diff < 0) -1.0 else 1.0
        var remaining = kotlin.math.abs(diff)
        while (remaining > 0.01) {
            val step = kotlin.math.min(remaining, maxPerStep)
            val fraction = step / maxPerStep
            session.applyCommand(ShipCommand(thrust = 0.0, turn = sign * fraction))
            remaining -= step
        }

        val newShip = session.playerShip()
        val rawDeg = newShip?.let { Math.toDegrees(it.heading) } ?: degrees
        val normalized = ((rawDeg % 360) + 360) % 360
        val degStr = String.format(java.util.Locale.US, "%.1f", normalized)
        println(AnsiRenderer.render(StyledText.success(
            "Heading set: ${degStr}°"
        )))
        showSystemState(session)
    }

    private suspend fun handleAutopilot(targetId: String) {
        val session = requireSession() ?: return
        val map = session.map

        // Формат "x y" → координаты
        val coordsFromNumbers = parseCoordinates(targetId)
        if (coordsFromNumbers != null) {
            session.setAutopilotTarget(coordsFromNumbers)
            println(AnsiRenderer.render(StyledText.success(
                messages.get("cli.autopilot_set", "(${coordsFromNumbers.x}, ${coordsFromNumbers.y})")
            )))
            return
        }

        when (val r = session.setAutopilotTargetById(targetId)) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(
                    messages.get("cli.autopilot_set", targetId)
                )))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(
                    messages.get("cli.autopilot_target_not_found", targetId)
                )))
            }
        }
    }

    private fun parseCoordinates(s: String): Coordinates? {
        val parts = s.trim().split("\\s+".toRegex())
        if (parts.size != 2) return null
        val x = parts[0].toIntOrNull() ?: return null
        val y = parts[1].toIntOrNull() ?: return null
        return Coordinates(x, y)
    }

    private suspend fun handleTick(count: Int?) {
        val session = requireSession() ?: return
        if (count != null && count == 0) {
            showSystemState(session)
            return
        }
        val n = count ?: 1
        session.tick(n)
        println(AnsiRenderer.render(StyledText.success(
            messages.get("cli.tick_advanced", n)
        )))
        showSystemState(session)
    }

    private suspend fun handleSpeed(scale: Double) {
        val session = requireSession() ?: return
        val timeScale = TimeScale.of(scale)
        session.setTimeScale(timeScale)
        println(AnsiRenderer.render(StyledText.success(
            messages.get("cli.speed_set", scale)
        )))
    }

    private suspend fun handleEnterSystem(systemId: String) {
        val loader = sessionLoader ?: run {
            println(AnsiRenderer.render(StyledText.error("Session loader not available")))
            return
        }
        val session = loader(systemId) ?: run {
            println(AnsiRenderer.render(StyledText.error(
                messages.get("cli.system_map_not_found", systemId)
            )))
            return
        }
        systemSession = session

        // Ленивая загрузка galaxy, если ещё не загружена
        if (!ensureGalaxyLoaded()) return

        // Синхронизировать galaxyEngine с текущей системой (без списания топлива)
        val galaxy = currentGalaxy
        val ge = galaxyEngine
        if (galaxy != null && ge != null) {
            val current = (ge.current() as? Result.Success)?.value
            val newGalaxyState = GalaxyState.Active(
                galaxyId = galaxy.id,
                currentSystemId = systemId,
                currentPlanetId = null,
                currentFacilityId = null,
                fuel = current?.fuel ?: 20,
                visitedSystemIds = (current?.visitedSystemIds ?: emptySet()) + systemId
            )
            ge.restore(galaxy, newGalaxyState)
        }

        println(AnsiRenderer.render(StyledText.success(
            messages.get("cli.entered_system", systemId)
        )))
        savePlayerState()
        showSystemState(session)
    }

    private fun showSystemState(session: FlightSession) {
        val state = session.state
        val map = session.map
        val player = session.playerShip() ?: return

        println(AnsiRenderer.render(StyledText.header(
            messages.get("cli.space_title", map.systemId)
        )))
        println()

        val mapRendered = SystemMapRenderer.render(session)
        if (mapRendered.isNotEmpty()) {
            println(mapRendered)
            println()
        }

        println(AnsiRenderer.render(StyledText.of(
            messages.get("cli.space_ship", player.ship.name), Style.PARAM
        )))
        println("  Position: (${player.coordinates.x}, ${player.coordinates.y})")
        val vxStr = String.format(java.util.Locale.US, "%.1f", player.velocity.vx)
        val vyStr = String.format(java.util.Locale.US, "%.1f", player.velocity.vy)
        val spdStr = String.format(java.util.Locale.US, "%.1f", player.speed)
        println("  Velocity: ($vxStr, $vyStr)  speed $spdStr")
        val headingDegrees = ((Math.toDegrees(player.heading) % 360) + 360) % 360
        val headingDeg = String.format(java.util.Locale.US, "%.0f", headingDegrees)
        println("  Heading: ${headingDeg}\u00b0")
        val hullStr = "${player.ship.hullHp}/${player.ship.maxHullHp}"
        val shieldStr = "${player.ship.shieldHp}/${player.ship.maxShieldHp}"
        val fuelStr = String.format(java.util.Locale.US, "%.1f", player.ship.fuel)
        val maxFuelStr = String.format(java.util.Locale.US, "%.1f", player.ship.maxFuel)
        println("  Hull: $hullStr  Shield: $shieldStr  Fuel: $fuelStr/$maxFuelStr")
        println()

        val navTick = session.state.tick

        println(AnsiRenderer.render(StyledText.subheader("  Navigation:")))
        map.planets.forEach { p ->
            val planetPos = p.positionAt(navTick)
            val dist = GridNavigator.distance(player.coordinates, planetPos)
            val distStr = String.format(java.util.Locale.US, "%.0f", dist)
            println("    Planet ${p.planetId.padEnd(20)} (${planetPos.x}, ${planetPos.y})  dist $distStr")
        }
        map.stations.forEach { s ->
            val stationPos = s.positionAt(navTick)
            val dist = GridNavigator.distance(player.coordinates, stationPos)
            val distStr = String.format(java.util.Locale.US, "%.0f", dist)
            println("    Station ${s.stationId.padEnd(20)} (${stationPos.x}, ${stationPos.y})  dist $distStr")
        }
        map.jumpPoints.forEach { j ->
            val dist = GridNavigator.distance(player.coordinates, j.coordinates)
            val distStr = String.format(java.util.Locale.US, "%.0f", dist)
            println("    Jump ${j.targetSystemId.padEnd(20)} (${j.coordinates.x}, ${j.coordinates.y})  dist $distStr")
        }
        println()

        val npcs = state.ships.values.filter { it.shipId != player.shipId }
        if (npcs.isNotEmpty()) {
            println(AnsiRenderer.render(StyledText.subheader("  Contacts:")))
            npcs.forEach { npc ->
                val dist = GridNavigator.distance(player.coordinates, npc.coordinates)
                val distStr = String.format(java.util.Locale.US, "%.0f", dist)
                val faction = npc.faction?.padEnd(12) ?: "-".padEnd(12)
                val shipName = npc.ship.name.padEnd(20)
                println("    $faction $shipName (${npc.coordinates.x}, ${npc.coordinates.y})  dist $distStr")
            }
            println()
        }

        val targetCoords = player.targetCoordinates
        if (targetCoords != null) {
            println(AnsiRenderer.render(StyledText.of(
                "  Autopilot: → (${targetCoords.x}, ${targetCoords.y})",
                Style.SUCCESS
            )))
        }
        println()
        val timeScaleVal = session.gameTime.timeScale.value
        println("  Tick ${state.tick}  Scale ${timeScaleVal}x  Commands: thrust, turn, autopilot, tick, speed, land, help")
    }

    private fun handleHelp() {
        println(messages.get("cli.help.quest"))
        println(messages.get("cli.help.start"))
        println(messages.get("cli.help.choose"))
        println(messages.get("cli.help.choose_short"))
        println(messages.get("cli.help.status"))
        println(messages.get("cli.help.status_short"))
        println(messages.get("cli.help.transitions"))
        println(messages.get("cli.help.transitions_short"))
        println()
        println(messages.get("cli.help.galaxy"))
        println(messages.get("cli.help.map"))
        println(messages.get("cli.help.goto"))
        println(messages.get("cli.help.goto_short"))
        println(messages.get("cli.help.system"))
        println(messages.get("cli.help.system_short"))
        println(messages.get("cli.help.land"))
        println(messages.get("cli.help.takeoff"))
        println(messages.get("cli.help.takeoff_short"))
        println(messages.get("cli.help.visit"))
        println(messages.get("cli.help.visit_short"))
        println(messages.get("cli.help.leave"))
        println(messages.get("cli.help.leave_short"))
        println()
        println(messages.get("cli.help.general"))
        println(messages.get("cli.help.save"))
        println(messages.get("cli.help.load"))
        println(messages.get("cli.help.player"))
        println(messages.get("cli.help.player_short"))
        println(messages.get("cli.help.inventory"))
        println(messages.get("cli.help.help"))
        println(messages.get("cli.help.help_short"))
        println(messages.get("cli.help.exit"))
        println(messages.get("cli.help.quit"))
        println(messages.get("cli.help.quit_short"))
        println()
        println(messages.get("cli.help.multiplayer_header"))
        println(messages.get("cli.help.mode"))
        println(messages.get("cli.help.players"))
        println(messages.get("cli.help.turn"))
        println(messages.get("cli.help.endturn"))
        println(messages.get("cli.help.whoami"))
        println(messages.get("cli.help.initiative"))
        println()
        println(messages.get("cli.help.templates"))
        println(messages.get("cli.help.events"))
        println(messages.get("cli.help.blueprints"))
        println()
        println(messages.get("cli.help.missions_header"))
        println(messages.get("cli.help.missions"))
        println(messages.get("cli.help.take"))
        println(messages.get("cli.help.questlog"))
        println(messages.get("cli.help.complete"))
        println()
        println(messages.get("cli.help.dialogues_header"))
        println(messages.get("cli.help.dialogue"))
        println(messages.get("cli.help.select"))
        println()
        println(messages.get("cli.help.flight"))
        println(messages.get("cli.help.enter"))
        println(messages.get("cli.help.thrust"))
        println(messages.get("cli.help.turn_flight"))
        println(messages.get("cli.help.autopilot"))
        println(messages.get("cli.help.tick"))
        println(messages.get("cli.help.speed"))
    }

    private suspend fun handlePlayerInfo() {
        val pe = playerEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.player_engine_not_available"))))
            return
        }
        val state = (pe.current() as? Result.Success)?.value ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.cannot_read_player_state"))))
            return
        }

        val lines = mutableListOf<StyledText>()
        lines += StyledText.header("+==================================================+")
        lines += StyledText.header(centerLine("Player: ${state.name}"))
        lines += StyledText.header("+==================================================+")
        lines += StyledText.normal("")
        lines += StyledText.of("  ${messages.get("player.credits")}:    ${state.credits}", Style.PARAM)
        val shipName = state.ship?.name ?: "None"
        lines += StyledText.of("  ${messages.get("player.ship")}:       $shipName", Style.PARAM)
        lines += StyledText.of("  ${messages.get("player.version")}:    ${state.version}", Style.PARAM)
        lines += StyledText.normal("")
        val inv = state.inventory
        lines += StyledText.subheader("  ${messages.get("player.inventory")} (${inv.size}):")
        if (inv.isEmpty) {
            lines += StyledText.normal("    ${messages.get("player.empty")}")
        } else {
            inv.all().sortedBy { it.templateId }.forEachIndexed { idx, item ->
                val line = formatInventoryLine(idx + 1, item)
                lines += StyledText.normal(line)
            }
        }
        lines += StyledText.normal("")
        lines += StyledText.subheader("  ${messages.get("player.reputation")}:")
        if (state.reputation.isEmpty()) {
            lines += StyledText.normal("    ${messages.get("player.none")}")
        } else {
            state.reputation.forEach { (factionId, value) ->
                val fName = factionRegistry?.get(factionId)?.name ?: factionId
                lines += StyledText.normal("    $fName: $value")
            }
        }
        println(AnsiRenderer.render(lines))
    }

    private fun formatInventoryLine(index: Int, item: org.oncraft.item.model.ItemInstance): String {
        val name = itemResolver?.displayName(item) ?: item.templateId
        val namePadded = name.padEnd(24)
        val count = "x${item.count}".padEnd(6)

        val stats = itemResolver?.mergedStats(item) ?: item.customStats
        val statsPart = if (stats.isEmpty()) {
            ""
        } else {
            val statsStr = stats.entries
                .sortedBy { it.key }
                .joinToString(", ") { "${it.key} ${it.value}" }
            "[$statsStr]"
        }

        return "    ${index}. $namePadded $count $statsPart".trimEnd()
    }

    private fun centerLine(text: String): String {
        val inner = 48
        if (text.length >= inner) return "| " + text.take(inner - 2) + " |"
        val padLeft = (inner - text.length) / 2
        val padRight = inner - text.length - padLeft
        return "|" + " ".repeat(padLeft) + text + " ".repeat(padRight) + "|"
    }

    private fun handleQuit() {
        println(messages.get("cli.goodbye"))
        throw QuitException()
    }

    private suspend fun handleLang(code: String) {
        when (code) {
            "en", "ru" -> {
                currentLocale = code
                messages = MessagesRegistry.forLocale(code)
                // Persist to PlayerState if available
                playerEngine?.let { pe ->
                    val currentState = (pe.current() as? Result.Success)?.value
                    if (currentState is PlayerState.Active) {
                        val newState = currentState.withLocale(code)
                        pe.restore(newState)
                    }
                }
                val langName = messages.get("lang.name.$code")
                println(AnsiRenderer.render(StyledText.success(
                    messages.get("cli.lang_changed", langName)
                )))
            }
            else -> {
                println(messages.get("cli.lang_invalid"))
            }
        }
    }

    private suspend fun handleMode(modeStr: String) {
        val me = multiplayerEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.multiplayer_unavailable"))))
            return
        }
        val mode = when (modeStr) {
            "single" -> GameMode.SINGLE
            "turn", "turn_based", "tb" -> GameMode.TURN_BASED
            "bg3" -> GameMode.BG3
            "async" -> GameMode.ASYNC
            else -> {
                println(AnsiRenderer.render(StyledText.error(messages.get("cli.mode_unknown", modeStr))))
                return
            }
        }
        val players = listOf(PlayerRef(me.localPlayerId, "Ranger", isHost = true, isMaster = true))
        val result = when (mode) {
            GameMode.SINGLE -> me.startSingle("Ranger")
            GameMode.TURN_BASED -> me.startTurnBased(players, me.localPlayerId)
            GameMode.BG3 -> me.startBg3(players, me.localPlayerId)
            GameMode.ASYNC -> me.startAsync(players, me.localPlayerId)
        }
        when (result) {
            is Result.Success -> println(AnsiRenderer.render(
                StyledText.success(messages.get("cli.mode_set", modeStr))
            ))
            is Result.Failure -> println(AnsiRenderer.render(
                StyledText.error(result.error.message ?: "mode failed")
            ))
        }
    }

    private suspend fun handlePlayers() {
        val me = multiplayerEngine ?: return
        val state = (me.current() as? Result.Success)?.value ?: run {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.no_multiplayer"))))
            return
        }
        println(AnsiRenderer.render(StyledText.header(messages.get("cli.players_title"))))
        state.players.forEach { p ->
            val marker = if (p.id == state.localPlayerId) "* " else "  "
            val dm = if (p.isMaster) " [DM]" else ""
            println("$marker${p.name} (${p.id})$dm")
        }
    }

    private suspend fun handleTurn() {
        val me = multiplayerEngine ?: return
        when (val modeResult = me.mode()) {
            is Result.Failure -> println(AnsiRenderer.render(
                StyledText.warning(messages.get("cli.no_multiplayer"))
            ))
            is Result.Success -> when (modeResult.value) {
                GameMode.TURN_BASED -> {
                    val current = (me.currentTurnPlayerId() as? Result.Success)?.value ?: "?"
                    println(AnsiRenderer.render(StyledText.of(
                        messages.get("cli.current_turn", current), Style.PARAM
                    )))
                    if (me.isMyTurn()) println(AnsiRenderer.render(
                        StyledText.success(messages.get("cli.your_turn"))
                    ))
                }
                GameMode.BG3 -> {
                    val current = (me.currentInitiativePlayer() as? Result.Success)?.value ?: "?"
                    println(AnsiRenderer.render(StyledText.of(
                        messages.get("cli.current_initiative", current), Style.PARAM
                    )))
                }
                GameMode.ASYNC -> {
                    val waiting = (me.waitingFor() as? Result.Success)?.value ?: emptyList()
                    println(AnsiRenderer.render(StyledText.of(
                        messages.get("cli.waiting_for", waiting.joinToString(", ")), Style.PARAM
                    )))
                }
                GameMode.SINGLE -> println(AnsiRenderer.render(
                    StyledText.normal(messages.get("cli.mode_single"))
                ))
            }
        }
    }

    private suspend fun handleEndTurn() {
        val me = multiplayerEngine ?: return
        when (val result = me.endTurn()) {
            is Result.Success -> {
                val next = (result.value as? MultiplayerState.TurnBased)?.currentTurnPlayerId ?: "?"
                println(AnsiRenderer.render(StyledText.success(
                    messages.get("cli.turn_passed", next)
                )))
            }
            is Result.Failure -> println(AnsiRenderer.render(
                StyledText.error(result.error.message ?: "endTurn failed")
            ))
        }
    }

    private suspend fun handleWhoAmI() {
        val me = multiplayerEngine ?: return
        println(AnsiRenderer.render(StyledText.of(
            messages.get("cli.you_are", me.localPlayerId), Style.PARAM
        )))
    }

    private suspend fun handleInitiative() {
        val me = multiplayerEngine ?: return
        val state = (me.current() as? Result.Success)?.value
        if (state !is MultiplayerState.Bg3) {
            println(AnsiRenderer.render(StyledText.warning(
                messages.get("cli.no_initiative")
            )))
            return
        }
        println(AnsiRenderer.render(StyledText.header(messages.get("cli.initiative_title"))))
        state.initiative.forEachIndexed { idx, entry ->
            val marker = if (idx == state.currentInitiativeIndex) ">" else " "
            val player = state.players.find { it.id == entry.playerId }
            println("$marker ${entry.order + 1}. ${player?.name ?: entry.playerId} (roll: ${entry.roll})")
        }
    }

    private fun handleEvents(limit: Int?) {
        val holder = eventBusHolder ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.events_unavailable"))))
            return
        }
        val n = limit ?: 20
        if (n <= 0) {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.events_invalid_limit", n))))
            return
        }
        val events = holder.store.recent(n)
        if (events.isEmpty()) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.events_empty"))))
            return
        }
        println(AnsiRenderer.render(StyledText.header(messages.get("cli.events_title", events.size))))
        println()
        events.forEach { e ->
            val typeName = e::class.simpleName ?: "?"
            println(AnsiRenderer.render(StyledText.of(
                "  [$typeName] ${e.timestampMs}", Style.PARAM
            )))
            println("    ${e.toString().take(120)}")
        }
    }

    private fun handleTemplates() {
        val reg = templateRegistry ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.templates_unavailable"))))
            return
        }
        if (reg.size() == 0) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.templates_empty"))))
            return
        }
        println(AnsiRenderer.render(StyledText.header(messages.get("cli.templates_title", reg.size()))))
        println()

        val byKind = reg.all().groupBy { it::class.simpleName ?: "unknown" }
        byKind.forEach { (kind, list) ->
            println(AnsiRenderer.render(StyledText.subheader("  $kind:")))
            list.sortedBy { it.id }.forEach { t ->
                println("    ${t.id.padEnd(24)} ${t.name}")
            }
            println()
        }
    }

    private fun handleBlueprints() {
        val reg = blueprintRegistry ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.blueprints_unavailable"))))
            return
        }
        if (reg.size() == 0) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.blueprints_empty"))))
            return
        }
        println(AnsiRenderer.render(StyledText.header(messages.get("cli.blueprints_title", reg.size()))))
        println()
        reg.all().sortedBy { it.id }.forEach { bp ->
            val kind = bp.kind.name.padEnd(8)
            val faction = (bp.faction ?: "-").padEnd(10)
            println("  ${bp.id.padEnd(24)} $kind $faction ${bp.displayName}")
        }
    }

    // ---- Mission handlers ----

    private suspend fun handleMissions() {
        val me = missionEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.missions_unavailable"))))
            return
        }
        val (systemId, planetId, facilityId) = currentLocationContext()
        if (facilityId == null) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.missions_need_facility"))))
            return
        }
        val progress = buildPlayerProgress()
        val available = me.availableAt(systemId ?: "", planetId ?: "", facilityId, progress)
        lastAvailableMissions = available
        if (available.isEmpty()) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.missions_empty"))))
            return
        }
        println(AnsiRenderer.render(StyledText.header(messages.get("cli.missions_title", available.size))))
        println()
        available.forEachIndexed { idx, mission ->
            println("  ${idx + 1}. ${mission.title} [${mission.id}]")
            val rewardStr = formatReward(mission)
            if (rewardStr.isNotEmpty()) {
                println("     Reward: $rewardStr")
            }
            println()
        }
    }

    private suspend fun handleTake(missionIdInput: String) {
        val me = missionEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.missions_unavailable"))))
            return
        }
        val missionId = resolveMissionId(missionIdInput, forComplete = false) ?: return
        val progress = buildPlayerProgress()
        val result = me.accept(missionId, progress)
        when (result) {
            is org.oncraft.core.errors.Result.Success -> {
                val activeMission = result.value.active.firstOrNull()?.mission
                if (activeMission != null) {
                    println(AnsiRenderer.render(StyledText.success(
                        messages.get("cli.mission_accepted", activeMission.title)
                    )))
                    println("  Objectives:")
                    activeMission.objectives.forEach { obj ->
                        println("    [ ] ${obj.description}")
                    }
                    syncMissionLogToPlayer(result.value)
                    savePlayerState()
                }
            }
            is org.oncraft.core.errors.Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "take failed")))
            }
        }
    }

    private fun handleQuestLog() {
        val me = missionEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.missions_unavailable"))))
            return
        }
        val log = me.log()
        if (log.isEmpty) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.questlog_empty"))))
            return
        }
        if (log.active.isNotEmpty()) {
            println(AnsiRenderer.render(StyledText.header(messages.get("cli.questlog_active", log.activeCount))))
            println()
            log.active.forEach { active ->
                val pct = active.progressPercent
                println("  ${active.mission.title} [$pct%]")
                active.mission.objectives.forEach { obj ->
                    val mark = if (obj.done) "[x]" else "[ ]"
                    println("    $mark ${obj.description}")
                }
                println()
            }
        }
        if (log.completed.isNotEmpty()) {
            println(AnsiRenderer.render(StyledText.header(messages.get("cli.questlog_completed", log.completedCount))))
            println()
            log.completed.forEach { completed ->
                println("  ✓ ${completed.mission.title}")
            }
            println()
        }
    }

    private suspend fun handleCompleteMission(missionIdInput: String) {
        val me = missionEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.missions_unavailable"))))
            return
        }
        val missionId = resolveMissionId(missionIdInput, forComplete = true) ?: return
        val log = me.log()
        val active = log.findActive(missionId)
        if (active == null) {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.mission_not_active", missionId))))
            return
        }
        val result = me.complete(missionId)
        when (result) {
            is org.oncraft.core.errors.Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(
                    messages.get("cli.mission_completed", active.mission.title)
                )))

                val reward = active.mission.reward
                val pe = playerEngine

                if (!reward.isEmpty) {
                    if (pe == null) {
                        println(AnsiRenderer.render(StyledText.warning(
                            messages.get("cli.player_engine_not_available")
                        )))
                    } else {
                        if (reward.credits > 0) {
                            when (val r = pe.addCredits(reward.credits)) {
                                is Result.Success -> println("    + ${reward.credits} credits")
                                is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                                    messages.get("cli.reward_failed", "credits", r.error.message ?: "unknown")
                                )))
                            }
                        }
                        reward.items.forEach { itemId ->
                            when (val r = pe.addItem(itemId, 1)) {
                                is Result.Success -> println("    + $itemId")
                                is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                                    messages.get("cli.reward_failed", itemId, r.error.message ?: "unknown")
                                )))
                            }
                        }
                        reward.reputation.forEach { (faction, value) ->
                            when (val r = pe.addReputation(faction, value)) {
                                is Result.Success -> println("    + $faction: $value")
                                is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                                    messages.get("cli.reward_failed", faction, r.error.message ?: "unknown")
                                )))
                            }
                        }
                    }
                }

                syncMissionLogToPlayer(result.value)
                savePlayerState()
            }
            is org.oncraft.core.errors.Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "complete failed")))
            }
        }
    }

    private suspend fun showMissionHint() {
        val me = missionEngine ?: return
        val log = me.log()
        if (log.active.isEmpty()) return

        log.active.forEach { active ->
            val m = active.mission

            if (active.allObjectivesDone) {
                println(AnsiRenderer.render(StyledText.success(
                    messages.get("cli.mission_ready", m.title, m.id)
                )))
                return@forEach
            }

            val progressStr = if (active.progressPercent > 0) {
                " (${active.progressPercent}%)"
            } else ""

            println(AnsiRenderer.render(StyledText.of(
                messages.get("cli.mission_in_progress", m.title, progressStr),
                Style.PARAM
            )))
        }
    }

    private suspend fun savePlayerState() {
        val ps = playerSource ?: return
        val state = (playerEngine?.current() as? Result.Success)?.value ?: return
        when (val r = ps.save(state)) {
            is Result.Success -> {}
            is Result.Failure -> System.err.println("Warning: player save failed: ${r.error.message}")
        }
    }

    // ---- Mission helpers ----

    private suspend fun currentLocationContext(): Triple<String?, String?, String?> {
        val systemId = systemSession?.map?.systemId
            ?: (galaxyEngine?.current()?.getOrNull() as? org.oncraft.galaxy.model.GalaxyState)?.currentSystemId
        val planetId = (galaxyEngine?.current()?.getOrNull() as? org.oncraft.galaxy.model.GalaxyState)?.currentPlanetId
        val facilityId = (galaxyEngine?.current()?.getOrNull() as? org.oncraft.galaxy.model.GalaxyState)?.currentFacilityId
        return Triple(systemId, planetId, facilityId)
    }

    private suspend fun buildPlayerProgress(): org.oncraft.mission.engine.PlayerProgress {
        val playerState = playerEngine?.current()?.getOrNull() as? PlayerState.Active ?: return org.oncraft.mission.engine.PlayerProgress.EMPTY
        val items = playerState.inventory.all().groupBy { it.templateId }.mapValues { it.value.sumOf { item -> item.count } }
        val reputation = playerState.reputation
        val completedMissionIds = playerState.missionLog.completed.map { it.mission.id }.toSet()
        return org.oncraft.mission.engine.PlayerProgress(
            items = items,
            reputation = reputation,
            completedMissionIds = completedMissionIds
        )
    }

    private suspend fun syncMissionLogToPlayer(log: org.oncraft.mission.model.MissionLog) {
        val pe = playerEngine ?: return
        val currentState = pe.current()?.getOrNull() as? PlayerState.Active ?: return
        val updated = (currentState as PlayerState).withMissionLog(log)
        pe.restore(updated)
    }

    private fun resolveMissionId(input: String, forComplete: Boolean): String? {
        val num = input.toIntOrNull()
        if (num == null) return input
        if (num < 1) return null
        val me = missionEngine ?: return null
        if (forComplete) {
            val candidates = me.log().active
            if (num > candidates.size) {
                println(AnsiRenderer.render(StyledText.error(
                    messages.get("cli.mission_index_out_of_range", num, candidates.size)
                )))
                return null
            }
            return candidates[num - 1].mission.id
        } else {
            val candidates = lastAvailableMissions
            if (num > candidates.size) {
                println(AnsiRenderer.render(StyledText.error(
                    messages.get("cli.mission_index_out_of_range", num, candidates.size)
                )))
                return null
            }
            return candidates[num - 1].id
        }
    }

    private fun formatReward(mission: org.oncraft.mission.model.Mission): String {
        val parts = mutableListOf<String>()
        if (mission.reward.credits > 0) {
            parts.add("${mission.reward.credits}cr")
        }
        if (mission.reward.items.isNotEmpty()) {
            parts.add(mission.reward.items.joinToString(", "))
        }
        if (mission.reward.reputation.isNotEmpty()) {
            parts.add(mission.reward.reputation.entries.joinToString(", ") { "${it.value} rep (${it.key})" })
        }
        return parts.joinToString("; ")
    }

    private suspend fun restorePlayerWithCredits(pe: org.oncraft.player.engine.PlayerEngineAPI, credits: Long) {
        val state = pe.current()?.getOrNull() as? PlayerState.Active ?: return
        pe.restore((state as PlayerState).withCredits(state.credits + credits))
    }

    private suspend fun addReputationToPlayer(pe: org.oncraft.player.engine.PlayerEngineAPI, faction: String, value: Int) {
        val state = pe.current()?.getOrNull() as? PlayerState.Active ?: return
        val newRep = state.reputation.toMutableMap()
        newRep[faction] = (newRep[faction] ?: 0) + value
        pe.restore(state.copy(
            reputation = newRep,
            version = state.version + 1
        ))
    }

    // ---- Dialogue handlers ----

    private var currentDialogueSessionId: String? = null
    private var currentDialogueId: String? = null

    private suspend fun handleDialogue(dialogueId: String, npcId: String) {
        val de = dialogueEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.dialogues_unavailable"))))
            return
        }

        val result = de.start(dialogueId, npcId)
        when (result) {
            is Result.Success -> {
                val session = result.value
                currentDialogueSessionId = session.sessionId
                currentDialogueId = session.dialogueId

                val node = session.dialogue.findNode(session.state.currentNodeId)
                if (node != null) {
                    println(AnsiRenderer.render(StyledText.header(
                        messages.get("cli.dialogue_started", session.dialogue.title)
                    )))
                    println()
                    println(AnsiRenderer.render(StyledText.of(
                        "${node.speaker}: ${node.text}", Style.SUCCESS
                    )))
                    println()
                    renderDialogueChoices(de, session.sessionId)
                    savePlayerState()
                }
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "dialogue start failed")))
            }
        }
    }

    private suspend fun renderDialogueChoices(de: DialogueEngine, sessionId: String) {
        val context = buildDialogueContext()
        val choices = de.getActiveChoices(sessionId, context)
        if (choices.isEmpty()) {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.dialogue_no_choices"))))
            println(AnsiRenderer.render(StyledText.normal(messages.get("cli.dialogue_end", currentDialogueId ?: "?"))))
            de.closeSession(sessionId)
            currentDialogueSessionId = null
            currentDialogueId = null
            return
        }

        println(AnsiRenderer.render(StyledText.subheader(messages.get("cli.dialogue_choices_title"))))
        choices.forEachIndexed { idx, choice ->
            val condStr = if (choice.conditions.isNotEmpty()) " [${choice.conditions.joinToString(", ") { it.expression }}]" else ""
            println("  ${idx + 1}. ${choice.text}$condStr")
        }
        println()
        println(AnsiRenderer.render(StyledText.normal(messages.get("cli.dialogue_choices_hint"))))
    }

    private suspend fun handleDialogueSelect(choiceIdInput: String) {
        val sessionId = currentDialogueSessionId ?: run {
            println(AnsiRenderer.render(StyledText.warning(messages.get("cli.no_active_dialogue"))))
            return
        }
        val de = dialogueEngine ?: run {
            println(AnsiRenderer.render(StyledText.error(messages.get("cli.dialogues_unavailable"))))
            return
        }

        val choiceId = resolveDialogueChoiceId(choiceIdInput, de, sessionId)
            ?: return

        val context = buildDialogueContext()
        val result = de.selectChoice(sessionId, choiceId, context)
        when (result) {
            is Result.Success -> {
                val execResult = result.value

                // Execute actions
                executeDialogueActionBatch(execResult.executedActions)
                savePlayerState()

                // Show next node text
                val nextNodeId = execResult.nextNodeId
                if (nextNodeId != null) {
                    val session = de.getSession(sessionId)
                    val node = session?.dialogue?.findNode(nextNodeId)
                    if (node != null) {
                        println()
                        println(AnsiRenderer.render(StyledText.of(
                            "${node.speaker}: ${node.text}", Style.SUCCESS
                        )))
                        println()
                        renderDialogueChoices(de, sessionId)
                    }
                } else {
                    // Terminal node - dialogue ends
                    println()
                    println(AnsiRenderer.render(StyledText.success(
                        messages.get("cli.dialogue_ended")
                    )))
                    de.closeSession(sessionId)
                    currentDialogueSessionId = null
                    currentDialogueId = null
                }
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(result.error.message ?: "dialogue select failed")))
            }
        }
    }

    private suspend fun executeDialogueActionBatch(actions: List<DialogueAction>) {
        actions.forEach { action ->
            executeDialogueAction(action)
        }
    }

    private suspend fun resolveDialogueChoiceId(input: String, de: DialogueEngine, sessionId: String): String? {
        val context = buildDialogueContext()
        val choices = de.getActiveChoices(sessionId, context)

        val num = input.toIntOrNull()
        if (num != null && num in 1..choices.size) {
            return choices[num - 1].id
        }

        // Try to match by choice id
        return choices.find { it.id == input }?.id
    }

    private suspend fun buildDialogueContext(): DialogueContext {
        val playerState = playerEngine?.current()?.getOrNull() as? PlayerState.Active
            ?: return DialogueContext.EMPTY

        val items = playerState.inventory.all().groupBy { it.templateId }.mapValues { it.value.sumOf { item -> item.count } }
        return DialogueContext(
            credits = playerState.credits.toInt(),
            items = items,
            reputation = playerState.reputation,
            completedDialogueIds = emptySet(),
            flags = emptyMap(),
            systemsUnlocked = emptySet()
        )
    }

    private suspend fun executeDialogueAction(action: DialogueAction) {
        val applier = dialogueActionApplier
        if (applier != null) {
            when (val r = applier.apply(action)) {
                is Result.Success -> { /* ok, silently */ }
                is Result.Failure -> println(AnsiRenderer.render(
                    StyledText.error(messages.get("cli.dialogue_action_failed",
                        r.error.message ?: "unknown"))
                ))
            }
        } else {
            // Fallback: legacy logic (если applier не передан)
            executeDialogueActionLegacy(action)
        }
    }

    private suspend fun executeDialogueActionLegacy(action: DialogueAction) {
        val pe = playerEngine
        when (action) {
            is DialogueAction.GiveCredits -> {
                if (pe != null) {
                    when (val r = pe.addCredits(action.amount)) {
                        is Result.Success -> println(AnsiRenderer.render(StyledText.success(
                            "    + ${action.amount} credits"
                        )))
                        is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                            messages.get("cli.reward_failed", "credits", r.error.message ?: "unknown")
                        )))
                    }
                }
            }
            is DialogueAction.TakeCredits -> {
                if (pe != null) {
                    when (val r = pe.addCredits(-action.amount)) {
                        is Result.Success -> println(AnsiRenderer.render(StyledText.success(
                            "    - ${action.amount} credits"
                        )))
                        is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                            messages.get("cli.reward_failed", "credits", r.error.message ?: "unknown")
                        )))
                    }
                }
            }
            is DialogueAction.GiveItem -> {
                if (pe != null) {
                    when (val r = pe.addItem(action.templateId, action.count)) {
                        is Result.Success -> println(AnsiRenderer.render(StyledText.success(
                            "    + $action.templateId (x${action.count})"
                        )))
                        is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                            messages.get("cli.reward_failed", action.templateId, r.error.message ?: "unknown")
                        )))
                    }
                }
            }
            is DialogueAction.TakeItem -> {
                if (pe != null) {
                    when (val r = pe.removeItem(action.templateId, action.count)) {
                        is Result.Success -> println(AnsiRenderer.render(StyledText.success(
                            "    - $action.templateId (x${action.count})"
                        )))
                        is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                            messages.get("cli.reward_failed", action.templateId, r.error.message ?: "unknown")
                        )))
                    }
                }
            }
            is DialogueAction.AddReputation -> {
                if (pe != null) {
                    when (val r = pe.addReputation(action.factionId, action.delta)) {
                        is Result.Success -> println(AnsiRenderer.render(StyledText.success(
                            "    + $action.factionId: ${action.delta}"
                        )))
                        is Result.Failure -> println(AnsiRenderer.render(StyledText.error(
                            messages.get("cli.reward_failed", action.factionId, r.error.message ?: "unknown")
                        )))
                    }
                }
            }
            is DialogueAction.SetFlag -> {
                println(AnsiRenderer.render(StyledText.of(
                    "    [flag] ${action.flagId} = ${action.value}", Style.PARAM
                )))
            }
            is DialogueAction.StartMission -> {
                println(AnsiRenderer.render(StyledText.success(
                    "    [mission] Started: ${action.missionId}"
                )))
                missionEngine?.let { me ->
                    val progress = buildPlayerProgress()
                    when (val acceptResult = me.accept(action.missionId, progress)) {
                        is Result.Success -> {
                            val activeMission = acceptResult.value.active.firstOrNull()?.mission
                            if (activeMission != null) {
                                println(AnsiRenderer.render(StyledText.success(
                                    messages.get("cli.mission_accepted", activeMission.title)
                                )))
                                syncMissionLogToPlayer(acceptResult.value)
                            }
                        }
                        is Result.Failure -> {
                            // Mission may already be accepted or prerequisites not met
                        }
                    }
                }
            }
            is DialogueAction.CompleteMission -> {
                missionEngine?.let { me ->
                    when (val completeResult = me.complete(action.missionId)) {
                        is Result.Success -> {
                            println(AnsiRenderer.render(StyledText.success(
                                messages.get("cli.mission_completed", action.missionId)
                            )))
                            syncMissionLogToPlayer(completeResult.value)
                        }
                        is Result.Failure -> {
                            // Mission may not be active or objectives not complete
                        }
                    }
                }
            }
            is DialogueAction.FailMission -> {
                println(AnsiRenderer.render(StyledText.warning(
                    "    [mission] Failed: ${action.missionId} (${action.reason})"
                )))
            }
            is DialogueAction.TriggerEvent -> {
                println(AnsiRenderer.render(StyledText.of(
                    "    [event] Triggered: ${action.eventId}${if (action.data.isNotEmpty()) " (${action.data})" else ""}", Style.PARAM
                )))
            }
            is DialogueAction.UnlockSystem -> {
                println(AnsiRenderer.render(StyledText.success(
                    "    [system] Unlocked: ${action.systemId}"
                )))
            }
            is DialogueAction.ModifyShipStat -> {
                println(AnsiRenderer.render(StyledText.of(
                    "    [ship] ${action.stat} ${action.delta}", Style.PARAM
                )))
            }
            is DialogueAction.AddSkill -> {
                println(AnsiRenderer.render(StyledText.success(
                    "    [skill] Learned: ${action.skillId}"
                )))
            }
        }
    }
}

/**
 * Extension interface for QuestSource that supports loading by file name.
 * Implemented by FileQuestSource in :app.
 */
interface LoadableQuestSource : QuestSource {
    suspend fun load(fileName: String): Result<Quest>
}

/**
 * Internal exception to signal CLI quit.
 */
private class QuitException : RuntimeException("quit", null, false, false)
