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
import org.oncraft.player.model.PlayerState
import org.oncraft.quest.model.QuestTriggerContext
import org.oncraft.quest.model.matches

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
}

private sealed interface PlanetUiState {
    data object Loading : PlanetUiState
    data class Ready(val planet: org.oncraft.galaxy.model.Planet) : PlanetUiState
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
    val player by produceState<PlayerState.Active?>(initialValue = null, playerRefresh) {
        value = (ctx.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
    }
    var screen by remember { mutableStateOf<Screen>(Screen.Galaxy) }
    var currentPlanetId by remember { mutableStateOf<String?>(null) }
    var currentFacilityId by remember { mutableStateOf<String?>(null) }
    var dialogueSessionId by remember { mutableStateOf<String?>(null) }
    var dialogueTick by remember { mutableStateOf(0) }
    var questTick by remember { mutableStateOf(0) }
    var questLoadedQuestId by remember { mutableStateOf<String?>(null) }
    var questError by remember { mutableStateOf<String?>(null) }
    var currentLanguage by remember { mutableStateOf("en") }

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

    Column(Modifier.fillMaxSize()) {
        player?.let { p ->
            PlayerHud(
                playerState = p,
                ship = ctx.playerShipRef,
                currentLanguage = currentLanguage,
                onLanguageChange = { newLang -> currentLanguage = newLang }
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
                            onSystemClick = { screen = Screen.System(it) }
                        )
                        is Screen.System -> {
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
                                    }
                                }
                            }

                            if (session != null) {
                                SystemMapView(
                                    session = session,
                                    onBack = { screen = Screen.Galaxy },
                                    onPlanetClick = { planetId ->
                                        scope.launch {
                                            kotlinx.coroutines.delay(50)
                                            when (val r = ctx.galaxyEngine.land(planetId)) {
                                                is Result.Success -> {
                                                    currentPlanetId = planetId
                                                    playerRefresh++
                                                    screen = Screen.Planet(planetId)
                                                }
                                                is Result.Failure -> {
                                                    System.err.println("[Land] failed: ${r.error.message}")
                                                }
                                            }
                                        }
                                    }
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Failed to load system: ${s.systemId}", color = Color.Red)
                                }
                            }
                        }
                        is Screen.Planet -> {
                            val planetState by produceState<PlanetUiState>(initialValue = PlanetUiState.Loading) {
                                value = when (val r = ctx.galaxyEngine.currentPlanet()) {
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
                                        planet = ps.planet,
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
                                            screen = Screen.Facility(facilityId)
                                        }
                                    )
                                }
                            }
                        }
                        is Screen.Facility -> {
                            val planetResult by produceState<org.oncraft.galaxy.model.Planet?>(initialValue = null) {
                                value = when (val r = ctx.galaxyEngine.currentPlanet()) {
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
                                        FacilityScreen(
                                            facility = facility,
                                            planet = pr,
                                            onBack = { 
                                                currentFacilityId = null
                                                screen = Screen.Planet(pr.id) 
                                            },
                                            onTalk = {
                                                currentFacilityId = s.facilityId
                                                screen = Screen.Dialogue("tutorial_intro", "local_player")
                                            },
                                            onQuests = {
                                                currentFacilityId = s.facilityId
                                                screen = Screen.QuestList(s.facilityId)
                                            }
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
                            
                            if (de == null || dialogue == null) {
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
                                                    }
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
                                onBack = { screen = Screen.Facility(s.facilityId) }
                            )
                        }
                        is Screen.Quest -> {
                            val facilityId = s.facilityId
                            // Загрузить и запустить квест (один раз)
                            LaunchedEffect(s.fileName, questLoadedQuestId) {
                                if (questLoadedQuestId == null && questError == null) {
                                    val loadResult = ctx.questSource.load(s.fileName)
                                    if (loadResult is Success) {
                                        val startResult = ctx.questEngine.start(loadResult.value)
                                        if (startResult is Success) {
                                            questLoadedQuestId = startResult.value.questId
                                        } else if (startResult is Failure) {
                                            System.err.println("[Quest] start failed: ${startResult.error.message}")
                                            questError = "Start failed: ${startResult.error.message}"
                                        }
                                    } else if (loadResult is Failure) {
                                        System.err.println("[Quest] load failed: ${loadResult.error.message}")
                                        questError = "Load failed: ${loadResult.error.message}"
                                    }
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
                                        }
                                    )
                                }
                            }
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
