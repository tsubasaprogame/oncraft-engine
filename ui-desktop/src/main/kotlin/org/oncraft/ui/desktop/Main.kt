package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.oncraft.app.AppContext
import org.oncraft.app.createAppContext
import org.oncraft.core.errors.Result
import org.oncraft.core.errors.Result.Failure
import org.oncraft.core.errors.Result.Success
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.withMissionLog
import org.oncraft.quest.model.QuestTriggerContext
import org.oncraft.quest.model.matches
import org.oncraft.mission.model.MissionObjective
import org.oncraft.tick.model.PausePolicy
import org.oncraft.tick.model.TickConfig
import org.oncraft.space.model.CelestialBody
import androidx.compose.runtime.rememberUpdatedState
import org.oncraft.tick.model.TickAccumulator
import org.oncraft.tick.model.TimeScale

private sealed interface AppState {
    data object Loading : AppState
    data class Ready(val ctx: AppContext) : AppState
    data class Error(val message: String) : AppState
}

private sealed interface Screen {
    data object Galaxy : Screen
    data class System(val systemId: String) : Screen
    data class Planet(val planetId: String) : Screen
    data class Facility(val facilityId: String) : Screen
    data class Dialogue(val dialogueId: String, val npcId: String) : Screen
    data class QuestList(val facilityId: String) : Screen
    data class Quest(val facilityId: String, val fileName: String) : Screen
    data class Missions(val returnTo: Screen) : Screen
}

private sealed interface PlanetUiState {
    data object Loading : PlanetUiState
    data class Ready(val planet: CelestialBody) : PlanetUiState
    data class Error(val message: String) : PlanetUiState
}

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "OnCraft") {
        MaterialTheme {
            val appState by produceState<AppState>(initialValue = AppState.Loading) {
                value = try {
                    val ctx = createAppContext(emptyArray())
                    AppState.Ready(ctx)
                } catch (e: Exception) {
                    AppState.Error("Init failed: ${e.message}")
                }
            }

            when (val st = appState) {
                is AppState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is AppState.Error -> Box(
                    Modifier.fillMaxSize().background(Color(0xFF0B1020)),
                    Alignment.Center
                ) {
                    Text(st.message, color = Color.Red)
                }
                is AppState.Ready -> OnCraftApp(st.ctx)
            }
        }
    }
}

@Composable
private fun OnCraftApp(ctx: AppContext) {
    var playerRefresh by remember { mutableStateOf(0) }
    var tickCounter by remember { mutableStateOf(0) }
    var lastTickTimeNanos by remember { mutableStateOf(0L) }
    var renderAlpha by remember { mutableStateOf(0f) }
    var prevShips by remember { mutableStateOf<Map<String, org.oncraft.entity.model.Coordinates>>(emptyMap()) }
    var prevCelestial by remember { mutableStateOf<Map<String, org.oncraft.entity.model.Coordinates>>(emptyMap()) }
    // Game speed multiplier (0.5x .. 5x). Tick rate is fixed (TickConfig.LOGIC_HZ).
    var timeScale by remember { mutableStateOf(TimeScale.NORMAL) }
    // TODO (TD-15.3): hard-coded until GameState exists (TD-10).
    // Then move to GameState.pausePolicy.
    val pausePolicy = PausePolicy.IN_GAME_ONLY
    var paused by remember { mutableStateOf(false) }
    val player by produceState<PlayerState.Active?>(initialValue = null, playerRefresh) {
        value = (ctx.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
    }
    var screen by remember { mutableStateOf<Screen>(Screen.Galaxy) }
    var currentPlanetId by remember { mutableStateOf<String?>(null) }
    var pendingLandId by remember { mutableStateOf<String?>(null) }
    var currentFacilityId by remember { mutableStateOf<String?>(null) }
    var dialogueSessionId by remember { mutableStateOf<String?>(null) }
    var dialogueTick by remember { mutableStateOf(0) }
    var questTick by remember { mutableStateOf(0) }
    var questLoadedQuestId by remember { mutableStateOf<String?>(null) }
    var questError by remember { mutableStateOf<String?>(null) }
    var missionTick by remember { mutableStateOf(0) }
    var currentLanguage by remember { mutableStateOf("en") }
    val messages = remember(currentLanguage) {
        MessagesRegistry.forLocale(currentLanguage)
    }

    LaunchedEffect(Unit) {
        val r = ctx.galaxyEngine.current()
        if (r is Result.Success) {
            currentPlanetId = r.value.currentPlanetId
        }
    }

    val scope = rememberCoroutineScope()

    val galaxyState by produceState<GalaxyLoadState>(initialValue = GalaxyLoadState.Loading) {
        value = when (val r = ctx.galaxySource.load()) {
            is Result.Success -> GalaxyLoadState.Ready(r.value)
            is Result.Failure -> GalaxyLoadState.Error(r.error.message ?: "galaxy load failed")
        }
    }

    var breadcrumbTick by remember { mutableStateOf(0) }
    LaunchedEffect(screen) { breadcrumbTick++ }

    // TD-15.5c: accumulator persists across timeScale changes via rememberUpdatedState.
    val currentTimeScale by rememberUpdatedState(timeScale)
    val currentPaused by rememberUpdatedState(paused)

    // TD-15.3: fixed logic tick rate (30 Hz) with accumulator for game speed.
    // See docs/TD-15-design.md.
    // TD-15.5c: key without timeScale/paused -> accumulator persists.
    LaunchedEffect(screen, pausePolicy) {
        val sysScreen = screen as? Screen.System ?: return@LaunchedEffect
        if (pausePolicy == PausePolicy.NEVER) return@LaunchedEffect

        var accumulator = TickAccumulator()
        while (true) {
            kotlinx.coroutines.delay(TickConfig.LOGIC_INTERVAL_MS)
            if (currentPaused) continue

            val step = accumulator.step(currentTimeScale.value)
            accumulator = step.next

            var landed = false
            var i = 0
            while (i < step.ticksToRun) {
                i++
                val session = ctx.sessionLoader(sysScreen.systemId)
                // Capture positions BEFORE tick (for interpolation).
                prevShips = session?.state?.ships?.mapValues { it.value.coordinates } ?: emptyMap()
                prevCelestial = session?.let { s ->
                    val t = s.state.tick
                    val m = mutableMapOf<String, org.oncraft.entity.model.Coordinates>()
                    s.map.planets.forEach { p ->
                        m[p.id] = p.positionAt(t)
                        p.moons.forEach { moon -> m["moon:${moon.id}"] = p.positionOfMoon(moon, t) }
                    }
                    s.map.stations.forEach { st -> m["st:${st.stationId}"] = st.positionAt(t) }
                    m
                } ?: emptyMap()
                session?.tick(1)
                tickCounter++
                renderAlpha = 0f

                // Auto-land when target reached.
                val pending = pendingLandId
                if (pending != null && session != null && session.canLand(pending)) {
                    when (val r = ctx.galaxyEngine.land(pending)) {
                        is Result.Success -> {
                            val sysSession = session as? org.oncraft.app.system.SystemSession
                            sysSession?.clearAutopilot()
                            sysSession?.teleportPlayerTo(pending)
                            currentPlanetId = pending
                            playerRefresh++
                            pendingLandId = null
                            // screen changes -> LaunchedEffect restarts
                            screen = Screen.Planet(pending)
                        }
                        is Result.Failure -> {
                            System.err.println("[AutoLand] failed: ${r.error.message}")
                            pendingLandId = null
                        }
                    }
                    landed = true
                    break
                }
            }

            lastTickTimeNanos = System.nanoTime()
            if (landed) continue
        }
    }

    // TD-15.3: renderAlpha from time since last logic tick (TickConfig interval).
    // Independent of game speed; keyed only on screen.
    LaunchedEffect(screen) {
        if (screen !is Screen.System) return@LaunchedEffect
        while (true) {
            androidx.compose.runtime.withFrameNanos { frameTimeNanos ->
                val sinceTickNanos = frameTimeNanos - lastTickTimeNanos
                renderAlpha = (sinceTickNanos.toFloat() / TickConfig.LOGIC_INTERVAL_NANOS.toFloat())
                    .coerceIn(0f, 1f)
            }
        }
    }

    val breadcrumb by produceState<String>(initialValue = "", breadcrumbTick) {
        val gs = galaxyState as? GalaxyLoadState.Ready ?: run { value = ""; return@produceState }
        val galaxy = gs.galaxy
        val state = (ctx.galaxyEngine.current() as? Result.Success)?.value
            ?: run { value = ""; return@produceState }
        val currentScreen = screen

        val parts = mutableListOf<String>()
        parts += "\uD83C\uDF0C" // Galaxy emoji

        val sysId = when (currentScreen) {
            is Screen.System -> currentScreen.systemId
            else -> galaxy.startSystemId
        }
        val sys = galaxy.systems[sysId]
        if (sys != null) {
            parts += sys.name
            val planet = sys.planets.find { it.id == state.currentPlanetId }
                ?: sys.planets.flatMap { it.moons }.find { it.id == state.currentPlanetId }
            if (planet != null) {
                parts += planet.name
                val facility = planet.facilities.find { it.id == state.currentFacilityId }
                if (facility != null) {
                    parts += facility.name
                }
            }
        }

        value = parts.joinToString(" > ")
    }

    val activeMissions = remember(breadcrumbTick, missionTick, galaxyState) {
        val galaxy = (galaxyState as? GalaxyLoadState.Ready)?.galaxy
        ctx.missionEngine.log().active.map { active ->
            val dest = computeMissionDestination(active, galaxy)
            val line = "📋 ${active.mission.title} (${active.progressPercent}%)"
            if (dest != null) "$line — $dest" else line
        }
    }

    val missionMarkers = remember(breadcrumbTick, missionTick, galaxyState) {
        val galaxy = (galaxyState as? GalaxyLoadState.Ready)?.galaxy ?: return@remember emptyMap<String, Int>()
        val log = ctx.missionEngine.log()

        val markers = mutableMapOf<String, Int>()
        log.active.forEach { active ->
            val sysId = missionNextSystem(active, galaxy)
            if (sysId != null) {
                markers[sysId] = (markers[sysId] ?: 0) + 1
            }
        }
        markers
    }

    Column(Modifier.fillMaxSize()) {
        player?.let { p ->
            PlayerHud(
                playerState = p,
                ship = ctx.playerShipRef,
                currentLanguage = currentLanguage,
                onLanguageChange = { newLang ->
                    currentLanguage = newLang
                    ctx.questSource.language = newLang
                },
                breadcrumb = breadcrumb,
                activeMissions = activeMissions,
                onMissionsClick = if (screen !is Screen.Missions) {
                    { screen = Screen.Missions(screen) }
                } else null,
                messages = messages,
                timeScale = if (screen is Screen.System) timeScale else null,
                paused = paused,
                onTimeScaleChange = { ts -> timeScale = ts; paused = false },
                onTogglePause = { paused = !paused }
            )
        }
        Box(Modifier.fillMaxSize()) {
            when (val gs = galaxyState) {
                is GalaxyLoadState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is GalaxyLoadState.Error -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(gs.message, color = Color.Red)
                }
                is GalaxyLoadState.Ready -> {
                    // Запустить galaxyEngine ОДИН раз при загрузке галактики
                    LaunchedEffect(gs) {
                        val current = ctx.galaxyEngine.current()
                        if (current is Result.Failure) {
                            val started = ctx.galaxyEngine.start(gs.galaxy)
                            if (started is Result.Failure) {
                                System.err.println("[Galaxy] start failed: ${started.error.message}")
                            }
                        }
                    }

                    when (val s = screen) {
                        is Screen.Galaxy -> GalaxyMapView(
                            galaxy = gs.galaxy,
                            currentSystemId = gs.galaxy.startSystemId,
                            markers = missionMarkers,
                            onSystemClick = { screen = Screen.System(it) }
                        )
                        is Screen.System -> {
                            val tickCounterVal = tickCounter
                            val session = remember(s.systemId) {
                                ctx.sessionLoader(s.systemId)
                            }

                            // Синхронизировать galaxyEngine с этой системой
                            LaunchedEffect(s.systemId) {
                                val readyGalaxy = galaxyState as? GalaxyLoadState.Ready
                                if (readyGalaxy != null) {
                                    val current = (ctx.galaxyEngine.current() as? Result.Success)?.value
                                    val newState = org.oncraft.galaxy.model.GalaxyState.Active(
                                        galaxyId = readyGalaxy.galaxy.id,
                                        currentSystemId = s.systemId,
                                        currentPlanetId = null,
                                        currentFacilityId = null,
                                        fuel = current?.fuel ?: readyGalaxy.galaxy.startFuel,
                                        visitedSystemIds = (current?.visitedSystemIds ?: emptySet()) + s.systemId
                                    )
                                    val restored = ctx.galaxyEngine.restore(readyGalaxy.galaxy, newState)
                                    if (restored is Result.Failure) {
                                        System.err.println("[Galaxy] restore failed: ${restored.error.message}")
                                    } else {
                                        currentPlanetId = null
                                        // Публикуем SystemJumpedEvent, чтобы missionEngine.progress() сработал
                                        val fromSystemId = current?.currentSystemId ?: ""
                                        if (fromSystemId != s.systemId) {
                                            ctx.eventBus.publish(
                                                org.oncraft.event.model.SystemJumpedEvent(
                                                    eventId = java.util.UUID.randomUUID().toString(),
                                                    timestampMs = System.currentTimeMillis(),
                                                    fromSystemId = fromSystemId,
                                                    toSystemId = s.systemId,
                                                    fuelCost = 0,
                                                    fuelLeft = newState.fuel
                                                )
                                            )
                                        }
                                    }
                                }
                            }

                            if (session != null) {
                                SystemMapView(
                                    session = session,
                                    tickCounter = tickCounterVal,
                                    prevShips = prevShips,
                                    prevCelestial = prevCelestial,
                                    renderAlpha = renderAlpha,
                                    onBack = { screen = Screen.Galaxy },
                                    onWorldClick = { coords ->
                                        // Одиночный ЛКМ — только waypoint, без посадки, пауза не снимается.
                                        scope.launch {
                                            kotlinx.coroutines.delay(50)
                                            val session = ctx.sessionLoader(s.systemId)
                                            if (session == null) {
                                                System.err.println("[WorldClick] session null")
                                                return@launch
                                            }
                                            val tick = session.state.tick

                                            // Планета в радиусе 20 — летим к планете, но НЕ садимся
                                            val planet = session.map.planets.firstOrNull { p ->
                                                org.oncraft.space.model.GridNavigator.distance(coords, p.positionAt(tick)) <= 20.0
                                            }
                                            if (planet != null) {
                                                session.setAutopilotTargetById(planet.id)
                                                return@launch
                                            }

                                            // Луна в радиусе 15 — летим, не садимся
                                            val moon = session.map.planets.firstNotNullOfOrNull { p ->
                                                p.moons.firstOrNull { m ->
                                                    org.oncraft.space.model.GridNavigator.distance(
                                                        coords, p.positionOfMoon(m, tick)
                                                    ) <= 15.0
                                                }
                                            }
                                            if (moon != null) {
                                                session.setAutopilotTargetById(moon.id)
                                                return@launch
                                            }

                                            // Свободный waypoint
                                            session.setAutopilotTarget(coords)
                                        }
                                    },

                                    onWorldDoubleClick = { coords ->
                                        // Двойной ЛКМ — снять паузу + авто-посадка если цель рядом, иначе waypoint.
                                        scope.launch {
                                            kotlinx.coroutines.delay(50)
                                            val session = ctx.sessionLoader(s.systemId)
                                            if (session == null) return@launch
                                            val tick = session.state.tick

                                            // Планета в радиусе 20
                                            val planet = session.map.planets.firstOrNull { p ->
                                                org.oncraft.space.model.GridNavigator.distance(coords, p.positionAt(tick)) <= 20.0
                                            }
                                            if (planet != null) {
                                                if (session.canLand(planet.id)) {
                                                    // уже рядом — садимся сразу
                                                    when (val r = ctx.galaxyEngine.land(planet.id)) {
                                                        is Result.Success -> {
                                                            val sysSession = session as? org.oncraft.app.system.SystemSession
                                                            sysSession?.clearAutopilot()
                                                            sysSession?.teleportPlayerTo(planet.id)
                                                            currentPlanetId = planet.id
                                                            playerRefresh++
                                                            screen = Screen.Planet(planet.id)
                                                        }
                                                        is Result.Failure -> System.err.println("[Land] failed: ${r.error.message}")
                                                    }
                                                } else {
                                                    // далеко — ставим автопилот + pendingLandId, снимаем паузу
                                                    val setResult = session.setAutopilotTargetById(planet.id)
                                                    if (setResult is Result.Success) pendingLandId = planet.id
                                                    paused = false
                                                }
                                                return@launch
                                            }

                                            // Луна в радиусе 15
                                            val moon = session.map.planets.firstNotNullOfOrNull { p ->
                                                p.moons.firstOrNull { m ->
                                                    org.oncraft.space.model.GridNavigator.distance(
                                                        coords, p.positionOfMoon(m, tick)
                                                    ) <= 15.0
                                                }
                                            }
                                            if (moon != null) {
                                                val setResult = session.setAutopilotTargetById(moon.id)
                                                if (setResult is Result.Success) pendingLandId = moon.id
                                                paused = false
                                                return@launch
                                            }

                                            // Пустое место — снять паузу + waypoint
                                            session.setAutopilotTarget(coords)
                                            paused = false
                                        }
                                    },
                                    messages = messages
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Failed to load system: ${s.systemId}", color = Color.Red)
                                }
                            }
                        }
                        is Screen.Planet -> {
                            val planetState by produceState<PlanetUiState>(initialValue = PlanetUiState.Loading) {
                                value = when (val r = ctx.galaxyEngine.currentCelestialBody()) {
                                    is Result.Success -> when (val p = r.value) {
                                        null -> PlanetUiState.Error("Not on any planet")
                                        else -> PlanetUiState.Ready(p)
                                    }
                                    is Result.Failure -> PlanetUiState.Error(r.error.message ?: "load failed")
                                }
                            }
                            when (val ps = planetState) {
                                is PlanetUiState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                                is PlanetUiState.Error -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text(ps.message, color = Color.Red)
                                }
                                is PlanetUiState.Ready -> {
                                    PlanetScreen(
                                        body = ps.planet,
                                        onTakeOff = {
                                            scope.launch {
                                                when (val r = ctx.galaxyEngine.takeOff()) {
                                                    is Result.Success -> {
                                                    currentPlanetId = null
                                                    currentFacilityId = null
                                                    playerRefresh++
                                                    val sysId = r.value.currentSystemId
                                                    if (sysId.isNotBlank()) {
                                                        screen = Screen.System(sysId)
                                                    } else {
                                                        System.err.println("[TakeOff] currentSystemId is blank, fallback to Galaxy")
                                                        screen = Screen.Galaxy
                                                    }
                                                    }
                                                    is Result.Failure -> {
                                                        System.err.println("[TakeOff] failed: ${r.error.message}")
                                                    }
                                                }
                                            }
                                        },
                                        onFacilityClick = { facilityId ->
                                            scope.launch {
                                                val r = ctx.galaxyEngine.enterFacility(facilityId)
                                                when (r) {
                                                    is Result.Success -> {
                                                        screen = Screen.Facility(facilityId)
                                                    }
                                                    is Result.Failure -> {
                                                        System.err.println("[Facility] enter failed: ${r.error.message}")
                                                    }
                                                }
                                            }
                                        },
                                        messages = messages
                                    )
                                }
                            }
                        }
                        is Screen.Facility -> {
                            val galaxyState by produceState<org.oncraft.galaxy.model.GalaxyState?>(initialValue = null) {
                                value = (ctx.galaxyEngine.current() as? Result.Success)?.value
                            }
                            val planetId = galaxyState?.currentPlanetId
                            val systemId = galaxyState?.currentSystemId

                            val planetResult by produceState<CelestialBody?>(initialValue = null) {
                                value = when (val r = ctx.galaxyEngine.currentCelestialBody()) {
                                    is Result.Success -> r.value
                                    is Result.Failure -> null
                                }
                            }
                            when (val pr = planetResult) {
                                null -> {
                                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                }
                                else -> {
                                    val facility = pr.facilities.find { it.id == s.facilityId }
                                    if (facility != null) {
                                        val log = ctx.missionEngine.log()
                                        val readyToTurnIn = log.active.filter { a ->
                                            a.allObjectivesDone && a.mission.returnToGiver
                                                && a.mission.giverFacilityId == facility.id
                                        }
                                        val objectiveHere = log.active.filter { a ->
                                            val next = a.nextObjective
                                            next is org.oncraft.mission.model.MissionObjective.VisitFacility
                                                && next.facilityId == facility.id
                                        }

                                        // Available missions here - get player inventory
                                        val playerInv = (player?.inventory ?: org.oncraft.inventory.model.Inventory.EMPTY)
                                        val progress = org.oncraft.mission.engine.PlayerProgress(
                                            items = playerInv.all()
                                                .groupBy { it.templateId }
                                                .mapValues { entry -> entry.value.sumOf { it.count } },
                                            reputation = (player?.reputation ?: emptyMap()),
                                            completedMissionIds = (player as? org.oncraft.player.model.PlayerState.Active)
                                                ?.missionLog?.completed?.map { it.mission.id }?.toSet() ?: emptySet()
                                        )
                                        val availableMissions = ctx.missionEngine.availableAt(
                                            systemId = systemId ?: "",
                                            planetId = planetId ?: "",
                                            facilityId = facility.id,
                                            progress = progress
                                        )
                                        val storyMissions = availableMissions.filter { it.isStory }
                                        val contractMissions = availableMissions.filter { it.isContract }

                                        // Available quests here
                                        val allQuests = ctx.questIndexSource.scan(currentLanguage)
                                        val context = org.oncraft.quest.model.QuestTriggerContext(
                                            systemId = systemId,
                                            planetId = planetId,
                                            facilityId = facility.id,
                                            npcId = null
                                        )
                                        val availableQuests = allQuests.filter { q ->
                                            q.triggers.isEmpty() || q.triggers.any { it.matches(context) }
                                        }

                                        FacilityScreen(
                                            facility = facility,
                                            body = pr,
                                            readyToTurnIn = readyToTurnIn,
                                            objectiveHere = objectiveHere,
                                            missionsCount = storyMissions.size,
                                            contractsCount = contractMissions.size,
                                            questsCount = availableQuests.size,
                                            onTalk = {
                                                currentFacilityId = s.facilityId
                                                screen = Screen.Dialogue("tutorial_intro", "local_player")
                                            },
                                            onMissions = {
                                                currentFacilityId = s.facilityId
                                                screen = Screen.Missions(Screen.Facility(s.facilityId))
                                            },
                                            onContracts = {
                                                currentFacilityId = s.facilityId
                                                screen = Screen.Missions(Screen.Facility(s.facilityId))
                                            },
                                            onQuests = {
                                                currentFacilityId = s.facilityId
                                                screen = Screen.QuestList(s.facilityId)
                                            },
                                            onTurnIn = { missionId ->
                                                scope.launch {
                                                    // ВАЖНО: найти активную миссию ДО complete — она удалится
                                                    val activeBefore = ctx.missionEngine.log().findActive(missionId)
                                                    val missionToComplete = activeBefore?.mission

                                                    val completeResult = ctx.missionEngine.complete(missionId)
                                                    when (completeResult) {
                                                        is Result.Success -> {
                                                            val ps = (ctx.playerEngine.current() as? Result.Success)?.value as? org.oncraft.player.model.PlayerState.Active
                                                            if (ps != null) {
                                                                ctx.playerEngine.restore(ps.withMissionLog(completeResult.value))

                                                                if (missionToComplete != null) {
                                                                    val reward = missionToComplete.reward
                                                                    System.err.println("[Mission] turn in '$missionId': reward=${reward.credits}cr, items=${reward.items.size}, rep=${reward.reputation.size}")
                                                                    if (reward.credits > 0) {
                                                                        val cr = ctx.playerEngine.addCredits(reward.credits)
                                                                        if (cr is Result.Failure) System.err.println("[Mission] addCredits failed: ${cr.error.message}")
                                                                    }
                                                                    reward.reputation.forEach { (f, d) ->
                                                                        val rr = ctx.playerEngine.addReputation(f, d)
                                                                        if (rr is Result.Failure) System.err.println("[Mission] addReputation failed: ${rr.error.message}")
                                                                    }
                                                                    reward.items.forEach { item ->
                                                                        val ri = ctx.playerEngine.addItem(item, 1)
                                                                        if (ri is Result.Failure) System.err.println("[Mission] addItem failed: ${ri.error.message}")
                                                                    }
                                                                } else {
                                                                    System.err.println("[Mission] activeBefore not found for $missionId")
                                                                }
                                                                playerRefresh++
                                                                missionTick++
                                                            }
                                                        }
                                                        is Result.Failure -> {
                                                            System.err.println("[Mission] complete failed: ${completeResult.error.message}")
                                                        }
                                                    }
                                                }
                                            },
                                            onBack = {
                                                scope.launch {
                                                    ctx.galaxyEngine.exitFacility()
                                                    currentFacilityId = null
                                                    if (planetId != null) screen = Screen.Planet(planetId)
                                                    else screen = Screen.Galaxy
                                                }
                                            },
                                            messages = messages
                                        )
                                    } else {
                                        System.err.println("[Facility] not found: ${s.facilityId}")
                                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                                            Text("Facility not found: ${s.facilityId}", color = Color.Red)
                                        }
                                    }
                                }
                            }
                        }
                        is Screen.Dialogue -> {
                            val de = ctx.dialogueEngine
                            val registry = ctx.dialogueRegistry
                            val dialogue = registry.get(s.dialogueId)
                            
                            if (dialogue == null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Dialogue not found: ${s.dialogueId}", color = Color.Red)
                                }
                            } else {
                                LaunchedEffect(s.dialogueId) {
                                    val r = de.start(s.dialogueId, s.npcId)
                                    if (r is Result.Success) {
                                        dialogueSessionId = r.value.sessionId
                                    }
                                }
                                
                                val sessionId = dialogueSessionId
                                if (sessionId == null) {
                                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                } else {
                                    val session = de.getSession(sessionId)
                                    if (session == null) {
                                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                                            Text("Session lost", color = Color.Red)
                                        }
                                    } else {
                                        val context = org.oncraft.dialogue.engine.DialogueContext.EMPTY
                                        val choices = de.getActiveChoices(sessionId, context)
                                        val node = session.dialogue.findNode(session.state.currentNodeId)
                                        if (node != null) {
                                            key(dialogueTick) {
                                                DialogueScreen(
                                                    dialogueTitle = session.dialogue.title,
                                                    currentNode = node,
                                                    availableChoices = choices,
                                                    onChoiceClick = { choiceId ->
                                                        scope.launch {
                                                            val r = de.selectChoice(sessionId, choiceId, context)
                                                            if (r is Result.Success) {
                                                                val exec = r.value
                                                                
                                                                // Применить все actions последовательно
                                                                exec.executedActions.forEach { action ->
                                                                    val applyResult = ctx.dialogueActionApplier.apply(action)
                                                                    if (applyResult is Result.Failure) {
                                                                        System.err.println("[Dialogue] apply failed: ${applyResult.error.message}")
                                                                    }
                                                                }
                                                                playerRefresh++
                                                                if (exec.nextNodeId == null) {
                                                                    de.closeSession(sessionId)
                                                                    dialogueSessionId = null
                                                                    screen = Screen.Planet(currentPlanetId ?: "")
                                                                } else {
                                                                    dialogueTick++
                                                                }
                                                            } else {
                                                                System.err.println("[Dialogue] select failed")
                                                            }
                                                        }
                                                    },
                                                    onClose = {
                                                        de.closeSession(sessionId)
                                                        dialogueSessionId = null
                                                        val fid = currentFacilityId ?: ""
                                                        screen = Screen.Facility(fid)
                                                    },
                                                    messages = messages
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is Screen.QuestList -> {
                            val allQuests = remember(currentLanguage) {
                                ctx.questIndexSource.scan(currentLanguage)
                            }
                            val galaxyState by produceState<org.oncraft.galaxy.model.GalaxyState?>(initialValue = null) {
                                value = (ctx.galaxyEngine.current() as? Result.Success)?.value
                            }
                            val context = QuestTriggerContext(
                                systemId = galaxyState?.currentSystemId,
                                planetId = galaxyState?.currentPlanetId,
                                facilityId = s.facilityId,
                                npcId = null
                            )
                            val filtered = allQuests.filter { q ->
                                q.triggers.isEmpty() ||
                                q.triggers.any { it.matches(context) }
                            }
                            QuestListScreen(
                                quests = filtered,
                                onQuestClick = { fileName ->
                                    screen = Screen.Quest(s.facilityId, fileName)
                                },
                                onBack = { screen = Screen.Facility(s.facilityId) },
                                messages = messages
                            )
                        }
                        is Screen.Quest -> {
                            val facilityId = s.facilityId
                            // Загрузить и запустить квест (один раз)
                            LaunchedEffect(s.fileName, currentLanguage) {
                                // При смене языка — сбросить и перезагрузить
                                questLoadedQuestId = null
                                questError = null
                                val loadResult = ctx.questSource.load(s.fileName)
                                if (loadResult is Success) {
                                    val startResult = ctx.questEngine.start(loadResult.value)
                                    if (startResult is Success) {
                                        questLoadedQuestId = startResult.value.questId
                                        questTick++
                                    } else if (startResult is Failure) {
                                        questError = startResult.error.message
                                    }
                                } else if (loadResult is Failure) {
                                    questError = loadResult.error.message
                                }
                            }

                            val questState by produceState<org.oncraft.quest.model.QuestState?>(initialValue = null, questTick) {
                                val r = ctx.questEngine.current()
                                value = if (r is Success) r.value else null
                            }
                            val transitions by produceState<List<org.oncraft.quest.model.Transition>>(initialValue = emptyList(), questTick) {
                                val r = ctx.questEngine.availableTransitions()
                                value = if (r is Success) r.value ?: emptyList() else emptyList()
                            }
                            val currentQuest = ctx.questEngine.currentQuestSync()

                            if (questError != null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Quest error:", color = Color.Red, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(8.dp))
                                        Text(questError!!, color = Color.Red, fontSize = 12.sp)
                                        Spacer(Modifier.height(16.dp))
                                        Button(onClick = { 
                                            questError = null
                                            questLoadedQuestId = null
                                            screen = Screen.Facility(facilityId)
                                        }) {
                                            Text("← Back")
                                        }
                                    }
                                }
                            } else if (questState == null || currentQuest == null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            } else {
                                val location = currentQuest.locations[questState!!.currentLocationId]
                                if (location == null) {
                                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                                        Text("Location not found: ${questState!!.currentLocationId}", color = Color.Red)
                                    }
                                } else {
                                    val status = when (questState) {
                                        is org.oncraft.quest.model.ActiveQuestState -> "ACTIVE"
                                        is org.oncraft.quest.model.CompletedQuestState -> "COMPLETED"
                                        is org.oncraft.quest.model.FailedQuestState -> "FAILED"
                                        else -> "UNKNOWN"
                                    }
                                    QuestScreen(
                                        questTitle = currentQuest.title,
                                        location = location,
                                        availableTransitions = transitions,
                                        parameters = questState!!.parameters,
                                        questStatus = status,
                                        onTransitionClick = { transitionId ->
                                            scope.launch {
                                                val r = ctx.questEngine.choose(transitionId)
                                                if (r is Success) {
                                                    questTick++
                                                } else if (r is Failure) {
                                                    System.err.println("[Quest] choose failed: ${r.error.message}")
                                                }
                                            }
                                        },
                                        onClose = {
                                            questLoadedQuestId = null
                                            screen = Screen.Facility(currentFacilityId ?: "")
                                        },
                                        messages = messages
                                    )
                                }
                            }
                        }
                        is Screen.Missions -> {
                            val galaxyState by produceState<org.oncraft.galaxy.model.GalaxyState?>(
                                initialValue = null, missionTick
                            ) {
                                value = (ctx.galaxyEngine.current() as? Result.Success)?.value
                            }

                            val progress by produceState<org.oncraft.mission.engine.PlayerProgress>(
                                initialValue = org.oncraft.mission.engine.PlayerProgress.EMPTY
                            ) {
                                val ps = (ctx.playerEngine.current() as? Result.Success)?.value as? PlayerState
                                if (ps == null || ps !is PlayerState.Active) {
                                    value = org.oncraft.mission.engine.PlayerProgress.EMPTY
                                } else {
                                    val items = ps.inventory.all()
                                        .groupBy { it.templateId }
                                        .mapValues { entry -> entry.value.sumOf { it.count } }
                                    value = org.oncraft.mission.engine.PlayerProgress(
                                        items = items,
                                        reputation = ps.reputation,
                                        completedMissionIds = ps.missionLog.completed.map { it.mission.id }.toSet()
                                    )
                                }
                            }

                            val available by produceState<List<org.oncraft.mission.model.Mission>>(
                                initialValue = emptyList(), missionTick
                            ) {
                                val gs = galaxyState
                                val prog = progress
                                if (gs == null) {
                                    value = emptyList()
                                } else {
                                    val sid = gs.currentSystemId ?: ""
                                    val pid = gs.currentPlanetId ?: ""
                                    val fid = gs.currentFacilityId ?: ""
                                    val result = ctx.missionEngine.availableAt(
                                        systemId = sid,
                                        planetId = pid,
                                        facilityId = fid,
                                        progress = prog
                                    )
                                    value = result
                                }
                            }

                            val log by produceState<org.oncraft.mission.model.MissionLog>(
                                initialValue = org.oncraft.mission.model.MissionLog.EMPTY, missionTick
                            ) {
                                value = ctx.missionEngine.log()
                            }

                            val showAvailable = s.returnTo is Screen.Facility

                            MissionScreen(
                                available = available,
                                active = log.active,
                                completed = log.completed,
                                showAvailable = showAvailable,
                                onAccept = { missionId ->
                                    scope.launch {
                                        val prog = progress
                                        val r = ctx.missionEngine.accept(missionId, prog)
                                        if (r is Success) {
                                            val updatedPlayer = (ctx.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
                                                ?: return@launch
                                            val updated = updatedPlayer.withMissionLog(r.value)
                                            ctx.playerEngine.restore(updated)
                                            missionTick++
                                        }
                                    }
                                },
                                onBack = { screen = s.returnTo },
                                messages = messages
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface GalaxyLoadState {
    data object Loading : GalaxyLoadState
    data class Ready(val galaxy: org.oncraft.galaxy.model.Galaxy) : GalaxyLoadState
    data class Error(val message: String) : GalaxyLoadState
}

private fun computeMissionDestination(
    active: org.oncraft.mission.model.MissionState.Active,
    galaxy: org.oncraft.galaxy.model.Galaxy?
): String? {
    if (galaxy == null) return null

    // Case 1: все objectives done — сдать
    if (active.allObjectivesDone && active.mission.returnToGiver) {
        val giverFacilityId = active.mission.giverFacilityId
        val giverSystemId = active.mission.giverSystemId
        val giverPlanetId = active.mission.giverPlanetId

        val sys = galaxy.systems[giverSystemId]
        val planet = sys?.planets?.find { it.id == giverPlanetId }
        val facility = planet?.facilities?.find { it.id == giverFacilityId }

        if (facility != null) return "сдать в ${facility.name}"
        if (planet != null) return "сдать на ${planet.name}"
        if (sys != null) return "сдать в ${sys.name}"
        return "сдать"
    }

    // Case 2: есть next objective — куда лететь/что делать
    val next = active.nextObjective ?: return null
    return when (next) {
        is MissionObjective.VisitSystem -> {
            val sys = galaxy.systems[next.systemId]
            if (sys != null) "лететь в ${sys.name}" else "лететь"
        }
        is MissionObjective.VisitPlanet -> {
            for (s in galaxy.systems.values) {
                val p = s.planets.find { it.id == next.planetId }
                if (p != null) return "лететь на ${p.name}"
            }
            "лететь"
        }
        is MissionObjective.VisitFacility -> {
            for (s in galaxy.systems.values) {
                for (p in s.planets) {
                    val f = p.facilities.find { it.id == next.facilityId }
                    if (f != null) return "лететь в ${f.name}"
                }
            }
            "лететь"
        }
        is MissionObjective.CollectItem -> "собрать ${next.templateId}"
        is MissionObjective.CompleteQuest -> "выполнить квест"
        is MissionObjective.CompleteQuestChain -> "выполнить цепочку"
    }
}

private fun missionNextSystem(
    active: org.oncraft.mission.model.MissionState.Active,
    galaxy: org.oncraft.galaxy.model.Galaxy
): String? {
    // Case 1: всё готово — сдавать у giver'а
    if (active.allObjectivesDone && active.mission.returnToGiver) {
        return active.mission.giverSystemId.ifBlank { null }
    }

    // Case 2: next objective
    val next = active.nextObjective ?: return null
    return when (next) {
        is MissionObjective.VisitSystem -> next.systemId
        is MissionObjective.VisitPlanet -> {
            for (sys in galaxy.systems.values) {
                if (sys.planets.any { it.id == next.planetId }) return sys.id
            }
            null
        }
        is MissionObjective.VisitFacility -> {
            for (sys in galaxy.systems.values) {
                for (p in sys.planets) {
                    if (p.facilities.any { it.id == next.facilityId }) return sys.id
                }
            }
            null
        }
        else -> null  // CollectItem, CompleteQuest — нет системы
    }
}
