package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.app.slices.root.*
import org.oncraft.core.errors.Result
import org.oncraft.core.errors.Result.Failure
import org.oncraft.core.errors.Result.Success
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.withMissionLog
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.quest.model.QuestTriggerContext
import org.oncraft.quest.model.matches
import org.oncraft.mission.model.MissionObjective
import org.oncraft.tick.model.PausePolicy
import org.oncraft.tick.model.TickConfig
import org.oncraft.space.model.CelestialBody
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.hit.CelestialHit
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.SellResult
import org.oncraft.market.model.MarketKind
import kotlin.math.roundToLong
import androidx.compose.runtime.rememberUpdatedState
import org.oncraft.tick.model.TickAccumulator
import org.oncraft.tick.model.TimeScale
import org.oncraft.audio.AudioEngine
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.PlayerStateChangedEvent

private val spaceAbortSignal = kotlinx.coroutines.flow.MutableStateFlow(0)

/**
 * TD-65 §5: сигнал клавиш камеры.
 * AWT-listener живёт в main() внутри Window{} и не видит cameraState/session,
 * поэтому используем тот же паттерн, что и spaceAbortSignal: клавиша → StateFlow.
 * Значения: "player" | "nearest" | "farthest" | "selected"
 */
private val cameraKeySignal = kotlinx.coroutines.flow.MutableStateFlow("")

private sealed interface AppState {
    data object Loading : AppState
    data class Ready(val root: RootSlices) : AppState
    data class Error(val message: String) : AppState
}

private data class TasksData(
    val quests: List<org.oncraft.quest.model.QuestMeta>,
    val story: List<org.oncraft.mission.model.Mission>,
    val lore: List<org.oncraft.mission.model.Mission>,
    val work: List<org.oncraft.mission.model.Mission>,
    val activeActivities: List<org.oncraft.activity.model.ActivityMeta>,
)

private sealed interface Screen {
    data object MainMenu : Screen
    data object Galaxy : Screen
    data class System(val systemId: String) : Screen
    data class Planet(val planetId: String) : Screen
    data class Facility(val facilityId: String) : Screen
    data class Dialogue(val dialogueId: String, val npcId: String) : Screen
    data class Quest(
        val facilityId: String,
        val fileName: String,
        val returnTo: Screen = Galaxy,
    ) : Screen
    data class TasksList(val facilityId: String) : Screen
    data class TaskMission(val facilityId: String, val missionId: String) : Screen
    data class ActivityDetail(
        val facilityId: String,
        val activityId: String,
        val returnTo: Screen = Galaxy,
    ) : Screen
    data class Missions(val returnTo: Screen) : Screen
    data class Ship(val returnTo: Screen = Galaxy) : Screen
    data class Market(val facilityId: String, val returnTo: Screen = Galaxy) : Screen
}

private sealed interface PlanetUiState {
    data object Loading : PlanetUiState
    data class Ready(val planet: CelestialBody) : PlanetUiState
    data class Error(val message: String) : PlanetUiState
}

private sealed interface GalaxyLoadState {
    data object Loading : GalaxyLoadState
    data class Ready(val galaxy: org.oncraft.galaxy.model.Galaxy) : GalaxyLoadState
    data class Error(val message: String) : GalaxyLoadState
}

fun main() = application {
    val windowState = rememberWindowState(
        size = DpSize(1400.dp, 900.dp),
        position = WindowPosition(Alignment.Center)
    )
    Window(
        onCloseRequest = ::exitApplication,
        title = "OnCraft",
        state = windowState
    ) {
        LaunchedEffect(window) {
            val listener = object : java.awt.event.KeyAdapter() {
                override fun keyPressed(e: java.awt.event.KeyEvent) {
                    if (e.keyCode == java.awt.event.KeyEvent.VK_SPACE) {
                        spaceAbortSignal.value = spaceAbortSignal.value + 1
                    }
                    // TD-65 §5: клавиши центрирования камеры.
                    // C / H — на игроке, X — ближайший враг, Z — дальний, F — выбранный.
                    when (e.keyCode) {
                        java.awt.event.KeyEvent.VK_C,
                        java.awt.event.KeyEvent.VK_H -> cameraKeySignal.value = "player"
                        java.awt.event.KeyEvent.VK_X -> cameraKeySignal.value = "nearest"
                        java.awt.event.KeyEvent.VK_Z -> cameraKeySignal.value = "farthest"
                        java.awt.event.KeyEvent.VK_F -> cameraKeySignal.value = "selected"
                    }
                }
            }
            window.addKeyListener(listener)
        }
        MaterialTheme(
            typography = androidx.compose.material3.Typography(
                bodyLarge = androidx.compose.ui.text.TextStyle(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
                ),
                bodyMedium = androidx.compose.ui.text.TextStyle(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
                ),
                bodySmall = androidx.compose.ui.text.TextStyle(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
                ),
                titleLarge = androidx.compose.ui.text.TextStyle(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
            )
        ) {
            val appState by produceState<AppState>(initialValue = AppState.Loading) {
                value = try {
                    val root = RootSlices.bootstrap(emptyArray())
                    AppState.Ready(root)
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
                is AppState.Ready -> OnCraftApp(st.root)
            }
        }
    }
}

/**
 * TD-21.6-f: хост рендера диалога.
 * Используется из `is Screen.Dialogue ->` (fallback) и будет использован
 * из `is Screen.Facility ->` (inline overlay поверх FacilityScreen).
 * Поведение — извлечено из исходного блока is Screen.Dialogue без изменений.
 */
@Composable
private fun DialogueHost(
    dialogueId: String,
    npcId: String,
    root: RootSlices,
    messages: org.oncraft.i18n.Messages,
    player: PlayerState.Active?,
    sessionId: String?,
    tick: Int,
    scope: kotlinx.coroutines.CoroutineScope,
    onSessionCreated: (String) -> Unit,
    onSessionCleared: () -> Unit,
    onTickAdvance: () -> Unit,
    onPlayerRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    val de = root.domain.dialogueEngine
    val registry = root.registry.dialogue
    val dialogue = registry.get(dialogueId)

    if (dialogue == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Dialogue not found: $dialogueId", color = Color.Red)
        }
    } else {
        LaunchedEffect(dialogueId) {
            val r = de.start(dialogueId, npcId, "local_player")
            if (r is Result.Success) {
                onSessionCreated(r.value.sessionId)
            }
        }

        val sid = sessionId
        if (sid == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val session = de.getSession(sid)
            if (session == null) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Session lost", color = Color.Red)
                }
            } else {
                val context = org.oncraft.dialogue.engine.DialogueContext(
                    activeActivityIds = player?.activities?.active?.keys?.toSet() ?: emptySet(),
                    readyToTurnInActivityIds = player?.activities?.active?.values
                        ?.filter { it.readyToTurnIn }
                        ?.map { it.activityId }
                        ?.toSet() ?: emptySet(),
                )
                val choices = de.getActiveChoices(sid, context)
                val node = session.dialogue.findNode(session.state.currentNodeId)
                if (node != null) {
                    key(tick) {
                        DialogueScreen(
                            dialogueTitle = session.dialogue.title,
                            currentNode = node,
                            availableChoices = choices,
                            onChoiceClick = { choiceId ->
                                scope.launch {
                                    val r = de.selectChoice(sid, choiceId, context)
                                    if (r is Result.Success) {
                                        val exec = r.value
                                        exec.executedActions.forEach { action ->
                                            val applyResult = when (action) {
                                                is DialogueAction.StartActivity -> {
                                                    root.session.activitySlices.accept(action.activityId)
                                                    Result.Success(Unit)
                                                }
                                                is DialogueAction.CompleteActivity -> {
                                                    root.session.activitySlices.completeTurnIn(action.activityId)
                                                    Result.Success(Unit)
                                                }
                                                else -> root.session.dialogueActionApplier.apply(action)
                                            }
                                            if (applyResult is Result.Failure) {
                                                System.err.println("[Dialogue] apply failed: ${applyResult.error.message}")
                                            }
                                        }
                                        onPlayerRefresh()
                                        if (exec.nextNodeId == null) {
                                            de.closeSession(sid)
                                            onSessionCleared()
                                            onBack()
                                        } else {
                                            onTickAdvance()
                                        }
                                    } else {
                                        System.err.println("[Dialogue] select failed")
                                    }
                                }
                            },
                            onClose = {
                                de.closeSession(sid)
                                onSessionCleared()
                                onBack()
                            },
                            messages = messages,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnCraftApp(root: RootSlices) {
    var playerRefresh by remember { mutableStateOf(0) }
    var hudTimeTick by remember { mutableLongStateOf(0L) }
    val renderState = remember { org.oncraft.ui.desktop.render.RenderState() }
    val cameraState = remember { org.oncraft.ui.desktop.render.CameraState() }
    // Game speed multiplier (0.5x .. 5x). Tick rate is fixed (TickConfig.LOGIC_HZ).
    var timeScale by remember { mutableStateOf(TimeScale.NORMAL) }
    // TODO (TD-15.3): hard-coded until GameState exists (TD-10).
    // Then move to GameState.pausePolicy.
    val pausePolicy = PausePolicy.IN_GAME_ONLY
    var paused by remember { mutableStateOf(true) }
    var combatPhaseSnapshot by remember { mutableStateOf<org.oncraft.combat.model.CombatPhase?>(null) }
    var combatWaypointSnapshot by remember { mutableStateOf<org.oncraft.entity.model.Coordinates?>(null) }
    var combatTargetSnapshot by remember { mutableStateOf<String?>(null) }
    var combatShotsSnapshot by remember { mutableStateOf<List<org.oncraft.combat.model.Shot>>(emptyList()) }
    var combatLastDamageSnapshot by remember { mutableStateOf(0) }
    var damageEventCounter by remember { mutableStateOf(0) }
    var damagePopupIsShield by remember { mutableStateOf(false) }
    var combatShotsPlayedCount by remember { mutableStateOf(0) }
    var combatTargetHpSnapshot by remember { mutableStateOf<Pair<Int, Int>?>(null) }  // (hull, shield)
    var autoContinue by remember { mutableStateOf(false) }
    var pendingAbort by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<PlayerState.Active?>(null) }

    // TD-52 Ф3: сообщение об ошибке разблокировки.
    var unlockError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        player = (root.session.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
    }
    // c.9.4: crossfade через хелпер navigateTo.
    var screen by remember { mutableStateOf<Screen>(Screen.MainMenu) }
    val screenFade = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // c.9.4: все переходы через navigateTo — двухфазный crossfade.
    val navigateTo: (Screen) -> Unit = { target ->
        println("[NAV] called: target=$target, screen=$screen, equal=${target == screen}")
        if (target != screen) {
            scope.launch {
                try {
                    println("[NAV] coroutine start: -> $target")
                    screenFade.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 200, easing = LinearEasing)
                    )
                    println("[NAV] fade-in done, setting screen=$target")
                    screen = target
                    kotlinx.coroutines.delay(40)
                    screenFade.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
                    )
                    println("[NAV] done: $target")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    println("[NAV] CANCELLED: $target")
                    throw e
                }
            }
        }
    }
    // c.8.2: настройки.
    val settingsStore = remember { org.oncraft.app.settings.SettingsStore(java.io.File(System.getProperty("oncraft.saves.dir") ?: "saves")) }
    var appSettings by remember { mutableStateOf(settingsStore.load()) }

    LaunchedEffect(Unit) {
        org.oncraft.audio.AudioEngine.masterVolume = appSettings.masterVolume
        org.oncraft.audio.AudioEngine.musicSpaceVolume = appSettings.musicSpaceVolume
        org.oncraft.audio.AudioEngine.musicPlanetVolume = appSettings.musicPlanetVolume
        org.oncraft.audio.AudioEngine.uiVolume = appSettings.uiVolume
        org.oncraft.audio.AudioEngine.combatVolume = appSettings.combatVolume
    }
    // TD-21.6-d: live PlayerState updates.
    // Обновляем player напрямую через scope.launch (Main dispatcher),
    // чтобы Compose гарантированно видел изменение.
    DisposableEffect(Unit) {
        val localPlayerId = root.session.playerEngine.playerId
        val unsub = root.core.eventBus.subscribe(EventListener { event ->
            // TD-21.6-d / TD-35 prep: реагируем только на локального игрока.
            // В коопе события удалённых игроков игнорируются.
            if (event is PlayerStateChangedEvent && event.playerId == localPlayerId) {
                scope.launch {
                    player = (root.session.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
                    playerRefresh++
                }
            }
        })
        onDispose { unsub() }
    }
    var showSettings by remember { mutableStateOf(false) }
    val currentSessionForHud by produceState<org.oncraft.app.system.SystemSession?>(
        initialValue = null,
        screen, playerRefresh
    ) {
        value = try {
            val gs = (root.domain.galaxyEngine.current() as? Result.Success)?.value
            val sysId = gs?.currentSystemId
            sysId?.let { root.session.sessionLoader(it) as? org.oncraft.app.system.SystemSession }
        } catch (e: Exception) { null }
    }

    val gameTimeStr = remember(hudTimeTick, currentSessionForHud) {
        currentSessionForHud?.time?.formattedCalendar()
    }
    var currentPlanetId by remember { mutableStateOf<String?>(null) }
    var currentParentPlanetId by remember { mutableStateOf<String?>(null) }
    var pendingLandId by remember { mutableStateOf<String?>(null) }
    var pendingLandParentId by remember { mutableStateOf<String?>(null) }
    var landingProgress by remember { mutableStateOf(0f) }  // 0..1
    var landingActive by remember { mutableStateOf(false) }
    var takeoffProgress by remember { mutableStateOf(0f) }
    var takeoffActive by remember { mutableStateOf(false) }
    var currentFacilityId by remember { mutableStateOf<String?>(null) }
    var dialogueSessionId by remember { mutableStateOf<String?>(null) }
    // TD-21.6-e: guard от повторного открытия hub-диалога.
    var lastHubFacilityId by remember { mutableStateOf<String?>(null) }
    var dialogueTick by remember { mutableStateOf(0) }
    // TD-21.6-f: активный диалог-оверлей поверх FacilityScreen.
    // Pair(dialogueId, npcId). null = оверлея нет.
    var activeDialogueOverlay by remember { mutableStateOf<Pair<String, String>?>(null) }
    var questTick by remember { mutableStateOf(0) }
    var questLoadedQuestId by remember { mutableStateOf<String?>(null) }
    var questError by remember { mutableStateOf<String?>(null) }
    var missionTick by remember { mutableStateOf(0) }
    var currentLanguage by remember { mutableStateOf(appSettings.language) }
    val messages = remember(currentLanguage) {
        MessagesRegistry.forLocale(currentLanguage)
    }

    LaunchedEffect(Unit) {
        val r = root.domain.galaxyEngine.current()
        if (r is Result.Success) {
            currentPlanetId = r.value.currentPlanetId
        }
    }

    // c.9.5: сбрасываем анимацию landing когда screen РЕАЛЬНО сменился на планету.
    // До этого момента корабль должен оставаться невидимым.
    LaunchedEffect(screen) {
        println("[HUB-GUARD] screen changed: $screen, lastHubFacilityId=$lastHubFacilityId")
        val isOnPlanet = screen is Screen.Planet ||
            screen is Screen.Facility ||
            screen is Screen.Dialogue ||
            screen is Screen.Quest ||
            screen is Screen.TasksList ||
            screen is Screen.TaskMission ||
            screen is Screen.Missions
        if (isOnPlanet && landingActive) {
            landingActive = false
            landingProgress = 0f
        }
        // TD-21.6-e: сброс hub-guard при выходе из Facility.
        // Facility → Dialogue → Facility: не сбрасываем (защита от зацикливания).
        // Facility → Planet/TasksList/System/... → Facility: сброс, hub откроется снова.
        when (screen) {
            is Screen.Facility, is Screen.Dialogue -> { /* keep */ }
            else -> lastHubFacilityId = null
        }
    }

    // c.9.7: music switching — MP3 через mp3spi, WAV через фильтр.
    LaunchedEffect(screen, combatPhaseSnapshot, currentPlanetId) {
        val inCombat = combatPhaseSnapshot != null
        val root = System.getProperty("oncraft.assets.dir") ?: "content/assets"

        val onPlanetOrFacility = screen is Screen.Planet ||
            screen is Screen.Facility ||
            screen is Screen.Dialogue ||
            screen is Screen.Quest ||
            screen is Screen.TasksList ||
            screen is Screen.TaskMission ||
            screen is Screen.Missions

        val planetId = currentPlanetId
        val parentId = currentParentPlanetId
        val rootFile = java.io.File(root)
        val ownAmbient = if (planetId != null) "audio/planets/${planetId}_ambient.mp3" else null
        val parentAmbient = if (parentId != null) "audio/planets/${parentId}_ambient.mp3" else null
        val ambientId = when {
            ownAmbient != null && java.io.File(rootFile, ownAmbient).exists() -> ownAmbient
            parentAmbient != null && java.io.File(rootFile, parentAmbient).exists() -> parentAmbient
            else -> ownAmbient  // пусть exists-проверка ниже отфильтрует
        }

        val wantId = when {
            inCombat -> "audio/music/combat.mp3"
            onPlanetOrFacility && ambientId != null -> ambientId
            else -> "audio/music/galaxy.mp3"
        }
        // Молча пропускаем, если файла нет — не спамим в stderr.
        if (java.io.File(root, wantId).exists()) {
            org.oncraft.audio.AudioEngine.playMusic(wantId)
        }
    }

    // c.2.9: take-off animation loop — независимо от screen.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(33L)
            if (takeoffActive) {
                takeoffProgress = (takeoffProgress + 0.05f).coerceAtMost(1f)
                if (takeoffProgress >= 1f) {
                    takeoffActive = false
                    takeoffProgress = 1f   // оставить 1, пока следующий кадр не покажет ship в полный размер
                }
            }
        }
    }

    /**
     * TD-65 §5: обработка клавиш центрирования камеры.
     * "Враг" = любой корабль в системе кроме игрока.
     */
    LaunchedEffect(Unit) {
        cameraKeySignal.collect { mode ->
            if (mode.isEmpty()) return@collect
            val sysScreen = screen as? Screen.System ?: return@collect
            val session = root.session.sessionLoader(sysScreen.systemId) as? org.oncraft.app.system.SystemSession
                ?: return@collect
            val player = session.playerShip()
            when (mode) {
                "player" -> cameraState.centerOnPlayer()
                "nearest", "farthest" -> {
                    if (player == null) return@collect
                    val enemies = session.state.ships.values.filter { it.shipId != session.playerShipId }
                    if (enemies.isEmpty()) return@collect
                    val px = player.positionFloat.first
                    val py = player.positionFloat.second
                    val sorted = enemies.sortedBy { s ->
                        val dx = (s.positionFloat.first - px).toDouble()
                        val dy = (s.positionFloat.second - py).toDouble()
                        dx * dx + dy * dy
                    }
                    val target = if (mode == "nearest") sorted.first() else sorted.last()
                    cameraState.centerOn(target.positionFloat.first, target.positionFloat.second)
                }
                "selected" -> {
                    // F: центрировать на выбранном объекте, если он есть.
                    // Сейчас "выбран" = цель боя (combatTargetSnapshot); иначе no-op.
                    val targetId = combatTargetSnapshot
                    if (targetId != null) {
                        val t = session.state.findShip(targetId)
                        if (t != null) {
                            cameraState.centerOn(t.positionFloat.first, t.positionFloat.second)
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        spaceAbortSignal.collect { v ->
            if (v == 0) return@collect
            val sysScreen = screen as? Screen.System ?: return@collect
            val sys = root.session.sessionLoader(sysScreen.systemId) as? org.oncraft.app.system.SystemSession
                ?: return@collect
            // TD-63/КР2: вне боя Space = прервать ход / запустить ход.
            if (sys.combatSession == null) {
                when (sys.worldPhase) {
                    org.oncraft.app.system.WorldPhase.RESOLVING -> sys.requestPauseAfterTurn()
                    org.oncraft.app.system.WorldPhase.PLANNING -> {
                        sys.startTurn()
                        playerRefresh++
                    }
                }
                return@collect
            }
            val cs = sys.combatSession ?: return@collect
            if (cs.state.isResolving) {
                pendingAbort = true
            } else {
                when (sys.endCombat()) {
                    is Result.Success -> {
                        combatPhaseSnapshot = null
                        combatWaypointSnapshot = null
                        combatTargetSnapshot = null
                        combatShotsSnapshot = emptyList()
                        combatLastDamageSnapshot = 0
                        autoContinue = false
                    }
                    else -> {}
                }
            }
        }
    }

    val galaxyState by produceState<GalaxyLoadState>(initialValue = GalaxyLoadState.Loading) {
        value = when (val r = root.content.galaxySource.load()) {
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
            // c.2.3: в бою пауза определяется фазой (PLANNING = paused), не UI-флагом.
            val sysForPause = screen as? Screen.System
            val sessionForPause = sysForPause?.let { root.session.sessionLoader(it.systemId) }
            val combatForPause = (sessionForPause as? org.oncraft.app.system.SystemSession)?.combatSession
            val inCombat = combatForPause != null
            val combatPhaseNow = combatForPause?.state?.phase
            val pausedNow = if (inCombat) {
                combatPhaseNow == org.oncraft.combat.model.CombatPhase.PLANNING
            } else {
                // TD-63: вне боя пауза = фаза мира PLANNING.
                val worldNow = (sessionForPause as? org.oncraft.app.system.SystemSession)?.worldPhase
                if (worldNow == null) currentPaused
                else worldNow == org.oncraft.app.system.WorldPhase.PLANNING
            }
            if (pausedNow) continue

            val step = accumulator.step(currentTimeScale.value)
            accumulator = step.next

            var landed = false
            var i = 0
            var didTick = false
            while (i < step.ticksToRun) {
                i++
                val session = root.session.sessionLoader(sysScreen.systemId)
                if (session != null) {
                    renderState.capturePrev(session)
                    val hadTarget = session.playerShip()?.targetCoordinates != null
                    session.tick(1)
                    hudTimeTick = session.gameTime.tick
                    val hasTarget = session.playerShip()?.targetCoordinates != null
                    if (hadTarget && !hasTarget && (session as? org.oncraft.app.system.SystemSession)?.combatSession == null) {
                        // KR2-style: arrival pauses the game for next order.
                        paused = true
                    }
                    didTick = true
                    val sysSnap = session as? org.oncraft.app.system.SystemSession
                    val cs = sysSnap?.combatSession
                    val snap = cs?.state?.phase
                    if (snap != combatPhaseSnapshot) {
                        combatPhaseSnapshot = snap
                    }
                    val wp = sysSnap?.let { sys ->
                        if (sys.combatSession == null) {
                            // c.2.7 fix: небоевой режим — тоже показываем флажок по target корабля.
                            sys.playerShip()?.targetCoordinates
                        } else {
                            val planWp = sys.combatSession?.state?.plans?.get(sys.playerShipId)?.firstWaypoint
                            planWp ?: sys.playerShip()?.targetCoordinates
                        }
                    }
                    if (wp != combatWaypointSnapshot) {
                        combatWaypointSnapshot = wp
                    }
                    val tgt = sysSnap?.combatSession?.state?.plans?.get(sysSnap.playerShipId)?.target
                    if (tgt != combatTargetSnapshot) {
                        combatTargetSnapshot = tgt
                    }
                    val shots = sysSnap?.combatSession?.state?.lastShots ?: emptyList()
                    if (shots != combatShotsSnapshot) {
                        combatShotsSnapshot = shots
                        val targetId = sysSnap?.combatSession?.state?.plans?.get(sysSnap.playerShipId)?.target
                        val newDmg = if (targetId != null) {
                            shots.filter { it.targetId == targetId }.sumOf { it.damage }
                        } else 0
                        if (newDmg > 0) {
                            combatLastDamageSnapshot = newDmg
                            // Тип урона: если hull упал — красный, если только shield — синий.
                            val targetShip = targetId?.let { sysSnap.state.findShip(it) }
                            val prevHp = combatTargetHpSnapshot
                            val hullLost = targetShip != null && prevHp != null &&
                                targetShip.ship.hullHp < prevHp.first
                            damagePopupIsShield = !hullLost
                            damageEventCounter++
                        } else {
                            combatLastDamageSnapshot = 0
                        }

                        // c.3.4: звук выстрела — на каждый новый shot игрока.
                        val playerShots = shots.count { it.shooterId == sysSnap?.playerShipId }
                        if (playerShots > combatShotsPlayedCount) {
                            repeat(playerShots - combatShotsPlayedCount) {
                                AudioEngine.play("audio/combat/laser.wav")
                            }
                        }
                        combatShotsPlayedCount = playerShots

                        // c.3.4: звук попадания/взрыва по цели.
                        if (targetId != null) {
                            val targetShip = sysSnap.state.findShip(targetId)
                            if (targetShip != null) {
                                val currentHp = targetShip.ship.hullHp to targetShip.ship.shieldHp
                                val prevHp = combatTargetHpSnapshot
                                if (prevHp != null && prevHp != currentHp) {
                                    val hpLost = (prevHp.first - currentHp.first) + (prevHp.second - currentHp.second)
                                    if (hpLost > 0) {
                                        // c.3.5: shield_down — только на переход >0 → 0, не на каждый удар.
                                        val justDied = prevHp.first > 0 && currentHp.first <= 0
                                        val shieldJustBroke = prevHp.second > 0 && currentHp.second <= 0
                                        when {
                                            justDied -> AudioEngine.play("audio/combat/explosion.wav")
                                            shieldJustBroke -> AudioEngine.play("audio/combat/shield_down.wav")
                                            currentHp.first < prevHp.first -> AudioEngine.play("audio/combat/hit.wav")
                                            else -> { /* щит поглотил — тихо */ }
                                        }
                                    }
                                }
                                combatTargetHpSnapshot = currentHp
                            } else {
                                combatTargetHpSnapshot = null
                            }
                        } else {
                            combatTargetHpSnapshot = null
                        }

                        // Если игрок больше не стрелял в этом ходу — обнулим счётчик для следующего RESOLVING.
                        if (sysSnap?.combatSession?.state?.isResolving != true) {
                            combatShotsPlayedCount = 0
                        }
                    }
                    // c.2.5: Space-abort — если игрок нажал Space в RESOLVING, прерываем после такта.
                    if (pendingAbort && sysSnap != null) {
                        val cs = sysSnap.combatSession
                        if (cs != null && cs.state.isPlanning) {
                            sysSnap.endCombat()
                            combatPhaseSnapshot = null
                            combatWaypointSnapshot = null
                            combatTargetSnapshot = null
                            combatShotsSnapshot = emptyList()
                            combatLastDamageSnapshot = 0
                            pendingAbort = false
                            pendingLandId = null
                            pendingLandParentId = null
                        }
                    }

                    // c.2.4: auto-continue с ранней остановкой (КР2-стиль).
                    // Продолжаем только если есть активное действие: живая цель или незавершённый путь.
                    if (autoContinue && sysSnap != null) {
                        val cs = sysSnap.combatSession
                        if (cs != null && cs.state.isPlanning) {
                            val plan = cs.state.plans[sysSnap.playerShipId]
                            val targetAlive = plan?.target?.let { tid ->
                                sysSnap.state.findShip(tid)?.ship?.isAlive == true
                            } ?: false
                            val stillFlying = sysSnap.playerShip()?.targetCoordinates != null
                            val hasAction = targetAlive || stillFlying
                            if (hasAction) {
                                cs.setReady(sysSnap.playerShipId, true)
                                cs.startResolution()
                                combatPhaseSnapshot = cs.state.phase
                            }
                            // Действий нет — оставляем PLANNING (пауза для игрока).
                        } else if (cs == null) {
                            // TD-63 §8: auto-continue вне боя. Только если есть
                            // незавершённое действие и игрок не просил паузу.
                            val stillFlyingWorld = sysSnap.playerShip()?.targetCoordinates != null
                            if (stillFlyingWorld && sysSnap.tryAutoContinueTurn()) {
                                // ход запущен — следующий тик loop его отработает
                            }
                        }
                    }
                }

                // Auto-land when target reached.
                val pending = pendingLandId
                if (pending != null && session != null && session.canLand(pending)) {
                    // c.2.8: анимация посадки — fade + shrink за 30 тиков.
                    if (!landingActive) {
                        landingActive = true
                        landingProgress = 0f
                    }
                    landingProgress = (landingProgress + 0.033f).coerceAtMost(1f)

                    if (landingProgress >= 1f) {
                        // Анимация закончилась — реальная посадка.
                        (session as? org.oncraft.app.system.SystemSession)?.let { sysS ->
                            if (sysS.combatSession != null) {
                                sysS.endCombat()
                                combatPhaseSnapshot = null
                                combatWaypointSnapshot = null
                                combatTargetSnapshot = null
                                combatShotsSnapshot = emptyList()
                                combatLastDamageSnapshot = 0
                            }
                            sysS.time = sysS.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
                            hudTimeTick = sysS.gameTime.tick
                        }
                        when (val r = root.domain.galaxyEngine.land(pending)) {
                        is Result.Success -> {
                            val sysSession = session as? org.oncraft.app.system.SystemSession
                            sysSession?.clearAutopilot()
                            sysSession?.teleportPlayerTo(pending)
                            currentPlanetId = pending
                            currentParentPlanetId = pendingLandParentId
                            playerRefresh++
                            pendingLandId = null
                            pendingLandParentId = null
                            // c.9.5: не сбрасываем landingActive — корабль останется
                            // невидимым (alpha=0) пока идёт затемнение. Сбросит LaunchedEffect(screen).
                            navigateTo(Screen.Planet(pending))
                        }
                        is Result.Failure -> {
                            landingActive = false
                            landingProgress = 0f
                            System.err.println("[AutoLand] failed: ${r.error.message}")
                            pendingLandId = null
                            pendingLandParentId = null
                        }
                        }
                    }
                    landed = true
                    break
                }
            }
            if (didTick) {
                renderState.markTick(System.nanoTime())
            }

            if (landed) continue
        }
    }

    val breadcrumb by produceState<String>(initialValue = "", breadcrumbTick) {
        val gs = galaxyState as? GalaxyLoadState.Ready ?: run { value = ""; return@produceState }
        val galaxy = gs.galaxy
        val state = (root.domain.galaxyEngine.current() as? Result.Success)?.value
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
        root.domain.missionEngine.log().active.map { active ->
            val dest = computeMissionDestination(active, galaxy)
            val line = "📋 ${active.mission.title} (${active.progressPercent}%)"
            if (dest != null) "$line — $dest" else line
        }
    }

    // TD-21.1: tracked Activities для HUD.
    val trackedActivities = remember(player, breadcrumbTick) {
        val p = player ?: return@remember emptyList<String>()
        val ids = p.activities.trackedIds
        ids.mapNotNull { id ->
            val activity = root.registry.activity.get(id) ?: return@mapNotNull null
            val active = p.activities.findActive(id) ?: return@mapNotNull null
            val meta = org.oncraft.activity.model.ActivityMeta(activity, active)
            "${activity.title} — ${meta.completedSteps}/${meta.totalSteps}"
        }
    }

    val missionMarkers = remember(breadcrumbTick, missionTick, galaxyState) {
        val galaxy = (galaxyState as? GalaxyLoadState.Ready)?.galaxy ?: return@remember emptyMap<String, Int>()
        val log = root.domain.missionEngine.log()

        val markers = mutableMapOf<String, Int>()
        log.active.forEach { active ->
            val sysId = missionNextSystem(active, galaxy)
            if (sysId != null) {
                markers[sysId] = (markers[sysId] ?: 0) + 1
            }
        }
        markers
    }

    Column(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                drawContent()
                // c.9.3: чёрный overlay поверх всего контента.
                val a = screenFade.value
                if (a > 0.005f) {
                    drawRect(Color.Black.copy(alpha = a))
                }
            }
    ) {
        // c.9.7: HUD не показываем в главном меню.
        if (screen !is Screen.MainMenu) player?.let { p ->
            PlayerHud(
                playerState = p,
                ship = root.session.playerShipRef,
                currentLanguage = currentLanguage,
                onLanguageChange = { newLang ->
                    currentLanguage = newLang
                    root.content.questSource.language = newLang
                },
                breadcrumb = breadcrumb,
                activeMissions = activeMissions,
                trackedActivities = trackedActivities,
                onMissionsClick = if (screen !is Screen.TasksList) {
                    { navigateTo(Screen.TasksList("")) }
                } else null,
                onShipClick = { navigateTo(Screen.Ship(returnTo = screen)) },
                messages = messages,
                worldPhase = (screen as? Screen.System)
                    ?.let { root.session.sessionLoader(it.systemId) }
                    ?.let { (it as? org.oncraft.app.system.SystemSession)?.worldPhase },
                onTurnClick = {
                    // TD-63/КР2: одна кнопка — прервать ход / запустить ход.
                    val sysScreen = screen as? Screen.System
                    val sys = sysScreen?.let { root.session.sessionLoader(it.systemId) }
                        as? org.oncraft.app.system.SystemSession
                    if (sys != null) {
                        if (sys.combatSession == null) {
                            when (sys.worldPhase) {
                                org.oncraft.app.system.WorldPhase.RESOLVING -> sys.requestPauseAfterTurn()
                                org.oncraft.app.system.WorldPhase.PLANNING -> sys.startTurn()
                            }
                        } else {
                            val csNow = sys.combatSession
                            if (csNow != null && csNow.state.isResolving) {
                                pendingAbort = true
                            } else {
                                when (sys.endCombat()) {
                                    is Result.Success -> {
                                        combatPhaseSnapshot = null
                                        combatWaypointSnapshot = null
                                        combatTargetSnapshot = null
                                        combatShotsSnapshot = emptyList()
                                        combatLastDamageSnapshot = 0
                                        autoContinue = false
                                    }
                                    else -> {}
                                }
                            }
                        }
                    }
                    playerRefresh++
                },
                autoContinue = autoContinue,
                onToggleAutoContinue = { autoContinue = !autoContinue },
                onSettingsClick = { showSettings = true },
                // TD-65 §8: кнопки центрирования камеры.
                onCenterClick = { cameraState.centerOnPlayer() },
                onCenterNearestEnemy = {
                    val sysScreen = screen as? Screen.System
                    val sys = sysScreen?.let { root.session.sessionLoader(it.systemId) }
                        as? org.oncraft.app.system.SystemSession
                    val player = sys?.playerShip()
                    if (sys != null && player != null) {
                        val enemies = sys.state.ships.values.filter { it.shipId != sys.playerShipId }
                        if (enemies.isNotEmpty()) {
                            val px = player.positionFloat.first
                            val py = player.positionFloat.second
                            val nearest = enemies.minByOrNull { s ->
                                val dx = (s.positionFloat.first - px).toDouble()
                                val dy = (s.positionFloat.second - py).toDouble()
                                dx * dx + dy * dy
                            }
                            if (nearest != null) {
                                cameraState.centerOn(nearest.positionFloat.first, nearest.positionFloat.second)
                            }
                        }
                    }
                },
                onCenterFarthestEnemy = {
                    val sysScreen = screen as? Screen.System
                    val sys = sysScreen?.let { root.session.sessionLoader(it.systemId) }
                        as? org.oncraft.app.system.SystemSession
                    val player = sys?.playerShip()
                    if (sys != null && player != null) {
                        val enemies = sys.state.ships.values.filter { it.shipId != sys.playerShipId }
                        if (enemies.isNotEmpty()) {
                            val px = player.positionFloat.first
                            val py = player.positionFloat.second
                            val farthest = enemies.maxByOrNull { s ->
                                val dx = (s.positionFloat.first - px).toDouble()
                                val dy = (s.positionFloat.second - py).toDouble()
                                dx * dx + dy * dy
                            }
                            if (farthest != null) {
                                cameraState.centerOn(farthest.positionFloat.first, farthest.positionFloat.second)
                            }
                        }
                    }
                },
                hasEnemies = run {
                    val sysScreen = screen as? Screen.System
                    val sys = sysScreen?.let { root.session.sessionLoader(it.systemId) }
                        as? org.oncraft.app.system.SystemSession
                    sys != null && sys.state.ships.keys.any { it != sys.playerShipId }
                },
                gameTime = gameTimeStr
            )
        }   // c.9.7: закрывает if (screen !is Screen.MainMenu)
        // c.8.2: диалог настроек — п��верх всего.
        if (showSettings) {
            SettingsDialog(
                settings = appSettings,
                currentLanguage = currentLanguage,
                messages = messages,
                onSettingsChange = { newSettings ->
                    appSettings = newSettings
                    settingsStore.save(newSettings)
                    currentLanguage = newSettings.language
                    root.content.questSource.language = newSettings.language
                },
                onClose = { showSettings = false }
            )
        }
        if (screen is Screen.MainMenu) {
            MainMenu(
                messages = messages,
                hasSave = false,
                onPlay = { navigateTo(Screen.Galaxy) },
                onContinue = { navigateTo(Screen.Galaxy) },
                onSettings = { showSettings = true },
                onExit = { kotlin.system.exitProcess(0) }
            )
            return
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
                        val current = root.domain.galaxyEngine.current()
                        if (current is Result.Failure) {
                            val started = root.domain.galaxyEngine.start(gs.galaxy)
                            if (started is Result.Failure) {
                                System.err.println("[Galaxy] start failed: ${started.error.message}")
                            }
                        }
                    }

                    when (val s = screen) {
                        is Screen.MainMenu -> { /* обработано выше, до Box */ }
                        is Screen.Galaxy -> GalaxyMapView(
                            galaxy = gs.galaxy,
                            currentSystemId = gs.galaxy.startSystemId,
                            markers = missionMarkers,
                            onSystemClick = { navigateTo(Screen.System(it)) }
                        )
                        is Screen.System -> {

                            val session = remember(s.systemId) {
                                root.session.sessionLoader(s.systemId)
                            }

                            // Синхронизировать galaxyEngine с этой системой
                            LaunchedEffect(s.systemId) {
                                val readyGalaxy = galaxyState as? GalaxyLoadState.Ready
                                if (readyGalaxy != null) {
                                    val current = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                                    val fromSystemId = current?.currentSystemId ?: ""
                                    val newState = org.oncraft.galaxy.model.GalaxyState.Active(
                                        galaxyId = readyGalaxy.galaxy.id,
                                        currentSystemId = s.systemId,
                                        currentPlanetId = null,
                                        currentFacilityId = null,
                                        fuel = current?.fuel ?: readyGalaxy.galaxy.startFuel,
                                        visitedSystemIds = (current?.visitedSystemIds ?: emptySet()) + s.systemId
                                    )
                                    val restored = root.domain.galaxyEngine.restore(readyGalaxy.galaxy, newState)
                                    if (restored is Result.Failure) {
                                        System.err.println("[Galaxy] restore failed: ${restored.error.message}")
                                    } else {
                                        // TD-21: публикация SystemJumpedEvent для Activity progress.
                                        if (fromSystemId.isNotBlank() && fromSystemId != s.systemId) {
                                            root.core.eventBus.publish(
                                                org.oncraft.event.model.SystemJumpedEvent(
                                                    eventId = org.oncraft.event.model.EventFactory.nextId(),
                                                    timestampMs = org.oncraft.event.model.EventFactory.now(),
                                                    fromSystemId = fromSystemId,
                                                    toSystemId = s.systemId,
                                                    fuelCost = 0,
                                                    fuelLeft = newState.fuel
                                                )
                                            )
                                        }
                                        currentPlanetId = null
                                        currentParentPlanetId = null
                                        // c.2.6: 1 час игрового времени за прыжок.
                                        (root.session.sessionLoader(s.systemId) as? org.oncraft.app.system.SystemSession)?.let { target ->
                                            target.time = target.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
                                            hudTimeTick = target.gameTime.tick
                                            paused = true
                                        }
                                    }
                                }
                            }

                            if (session != null) {
                                Box(Modifier.fillMaxSize()) {
                                SystemMapView(
                                    session = session,
                                    assetRegistry = root.registry.asset,
                                    renderState = renderState,
                                    cameraState = cameraState,
                                    onBack = { navigateTo(Screen.Galaxy) },
                                    onWorldClick = { coords, celestialHit ->
                                        // Одиночный ЛКМ — только waypoint, без посадки, пауза не снимается.
                                        scope.launch {
                                            val sysNow = session as? org.oncraft.app.system.SystemSession
                                            val csNow = sysNow?.combatSession
                                            if (sysNow != null && csNow != null && csNow.state.isPlanning) {
                                                // TD-20.1: сначала hit-test по врагам, потом waypoint.
                                                val hitRadius = 25f
                                                val clickedShip = sysNow.state.ships.values.firstOrNull { s ->
                                                    if (s.shipId == sysNow.playerShipId) return@firstOrNull false
                                                    val dx = (s.positionFloat.first - coords.x).toDouble()
                                                    val dy = (s.positionFloat.second - coords.y).toDouble()
                                                    kotlin.math.sqrt(dx * dx + dy * dy) <= hitRadius
                                                }
                                                if (clickedShip != null) {
                                                    when (val r = csNow.setTarget(sysNow.playerShipId, clickedShip.shipId)) {
                                                        is Result.Success -> {
                                                            combatTargetSnapshot = clickedShip.shipId
                                                        }
                                                        is Result.Failure -> {
                                                            System.err.println("[Combat] setTarget failed: ${r.error.message}")
                                                        }
                                                    }
                                                    return@launch
                                                }

                                                // c.X: hit-test планеты/луны — setWaypointObject (упреждение + auto-land).
                                                val tickNow = sysNow.state.tick
                                                // TD-57: celestial hit приходит из SystemMapView (screen-space).
                                                when (celestialHit) {
                                                    is CelestialHit.Moon -> {
                                                        val moonHit = sysNow.map.planets
                                                            .firstNotNullOfOrNull { p -> p.findMoon(celestialHit.id) }
                                                        val moonHitPos = moonHit?.let {
                                                            sysNow.map.planets.firstNotNullOfOrNull { p ->
                                                                if (p.findMoon(it.id) == null) null
                                                                else p.positionOfMoon(it, tickNow)
                                                            }
                                                        }
                                                        if (moonHitPos != null) {
                                                            // TD-57: single click — waypoint only, no landing.
                                                            csNow.setWaypointObject(sysNow.playerShipId, celestialHit.id, moonHitPos)
                                                            combatWaypointSnapshot = moonHitPos
                                                            return@launch
                                                        }
                                                    }
                                                    is CelestialHit.Planet -> {
                                                        val planetHit = sysNow.map.planets.firstOrNull { p -> p.id == celestialHit.id }
                                                        if (planetHit != null) {
                                                            // TD-57: single click — waypoint only, no landing. Double click = land.
                                                            csNow.setWaypointObject(sysNow.playerShipId, planetHit.id, planetHit.positionAt(tickNow))
                                                            combatWaypointSnapshot = planetHit.positionAt(tickNow)
                                                            return@launch
                                                        }
                                                    }
                                                    null -> { /* пустое место — waypoint ниже */ }
                                                }

                                                // Иначе — waypoint.
                                                when (val r = csNow.setWaypoint(sysNow.playerShipId, coords)) {
                                                    is Result.Success -> {
                                                        combatWaypointSnapshot = coords
                                                    }
                                                    is Result.Failure -> {
                                                        System.err.println("[Combat] setWaypoint failed: ${r.error.message}")
                                                    }
                                                }
                                                return@launch
                                            }
                                            kotlinx.coroutines.delay(50)
                                            val session = root.session.sessionLoader(s.systemId)
                                            if (session == null) {
                                                System.err.println("[WorldClick] session null")
                                                return@launch
                                            }
                                            val tick = session.state.tick

                                            // TD-57: celestial hit приходит из SystemMapView (screen-space).
                                            when (celestialHit) {
                                                is CelestialHit.Moon -> {
                                                    session.setAutopilotTargetById(celestialHit.id)
                                                    return@launch
                                                }
                                                is CelestialHit.Planet -> {
                                                    session.setAutopilotTargetById(celestialHit.id)
                                                    return@launch
                                                }
                                                null -> { /* пустое место — waypoint ниже */ }
                                            }

                                            // Свободный waypoint
                                            session.setAutopilotTarget(coords)
                                        }
                                    },

                                    onWorldDoubleClick = { coords, celestialHit ->
                                        scope.launch {
                                            val session = root.session.sessionLoader(s.systemId)
                                            if (session == null) return@launch

                                            // c.2.6: в бою double-click по планете/луне → waypoint + pendingLandId.
                                            val sysNow = session as? org.oncraft.app.system.SystemSession
                                            val csNow = sysNow?.combatSession
                                            if (sysNow != null && csNow != null && csNow.state.isPlanning) {
                                                val tickNow = sysNow.state.tick
                                                // TD-57: celestial hit приходит из SystemMapView (screen-space).
                                                when (celestialHit) {
                                                    is CelestialHit.Planet -> {
                                                        val planetHit = sysNow.map.planets.firstOrNull { p -> p.id == celestialHit.id }
                                                        if (planetHit != null) {
                                                            val pp = planetHit.positionAt(tickNow)
                                                            csNow.setWaypointObject(sysNow.playerShipId, planetHit.id, pp)
                                                            combatWaypointSnapshot = pp
                                                            pendingLandId = planetHit.id
                                                            pendingLandParentId = null
                                                            return@launch
                                                        }
                                                    }
                                                    is CelestialHit.Moon -> {
                                                        val mPos = sysNow.map.planets.firstNotNullOfOrNull { p ->
                                                            val mm = p.findMoon(celestialHit.id) ?: return@firstNotNullOfOrNull null
                                                            p.positionOfMoon(mm, tickNow)
                                                        } ?: coords
                                                        csNow.setWaypointObject(sysNow.playerShipId, celestialHit.id, mPos)
                                                        combatWaypointSnapshot = mPos
                                                        pendingLandId = celestialHit.id
                                                        pendingLandParentId = sysNow.map.planets
                                                            .firstOrNull { p -> p.findMoon(celestialHit.id) != null }?.id
                                                        System.err.println("[Combat] dbl-click moon ${celestialHit.id}: auto-land on arrival")
                                                        return@launch
                                                    }
                                                    null -> { /* пустое место — waypoint ниже */ }
                                                }
                                                // Пустое место — waypoint.
                                                csNow.setWaypoint(sysNow.playerShipId, coords)
                                                combatWaypointSnapshot = coords
                                                return@launch
                                            }

                                            // Non-combat путь.
                                            kotlinx.coroutines.delay(50)
                                            val tick = session.state.tick

                                            // TD-57: celestial hit приходит из SystemMapView (screen-space).
                                            when (celestialHit) {
                                                is CelestialHit.Moon -> {
                                                    val parentId = session.map.planets
                                                        .firstOrNull { p -> p.findMoon(celestialHit.id) != null }?.id
                                                    val setResult = session.setAutopilotTargetById(celestialHit.id)
                                                    if (setResult is Result.Success) {
                                                        pendingLandId = celestialHit.id
                                                        pendingLandParentId = parentId
                                                    }
                                                    paused = false
                                                    return@launch
                                                }
                                                is CelestialHit.Planet -> {
                                                    val setResult = session.setAutopilotTargetById(celestialHit.id)
                                                    if (setResult is Result.Success) {
                                                        pendingLandId = celestialHit.id
                                                        pendingLandParentId = null
                                                    }
                                                    paused = false
                                                    return@launch
                                                }
                                                null -> { /* пустое место — waypoint ниже */ }
                                            }

                                            // Пустое место — снять паузу + waypoint
                                            session.setAutopilotTarget(coords)
                                            paused = false
                                        }
                                    },
                                    messages = messages,
                                    combatPhase = combatPhaseSnapshot,
                                    combatWaypoint = combatWaypointSnapshot,
                                    combatTarget = combatTargetSnapshot,
                                    combatShots = combatShotsSnapshot,
                                    landingProgress = landingProgress,
                                    landingActive = landingActive,
                                    takeoffProgress = takeoffProgress,
                                    takeoffActive = takeoffActive,
                                    combatLastDamage = combatLastDamageSnapshot,
    damageEventCounter = damageEventCounter,
    damagePopupIsShield = damagePopupIsShield,
                                    autoContinue = autoContinue,
                                    onToggleAutoContinue = { autoContinue = it },
                                    worldPhase = (session as? org.oncraft.app.system.SystemSession)?.worldPhase
                                        ?: org.oncraft.app.system.WorldPhase.PLANNING,
                                    onTurn = {
                                        val sys = session as? org.oncraft.app.system.SystemSession
                                        if (sys != null) {
                                            when (val r = sys.startTurn()) {
                                                is Result.Success -> { /* ok */ }
                                                is Result.Failure -> {
                                                    System.err.println("[Turn] startTurn failed: ${r.error.message}")
                                                }
                                            }
                                        }
                                        playerRefresh++
                                    },
                                    onStartCombat = {
                                        val sys = session as? org.oncraft.app.system.SystemSession
                                        if (sys == null) {
                                            // no session
                                        } else {
                                            val enemyId = sys.state.ships.keys.firstOrNull { it != sys.playerShipId }
                                            if (enemyId != null) {
                                                when (val r = sys.startCombat(enemyId)) {
                                                    is Result.Success -> println("[Combat] started vs $enemyId")
                                                    is Result.Failure -> System.err.println("[Combat] start failed: ${r.error.message}")
                                                }
                                                combatPhaseSnapshot = sys.combatSession?.state?.phase
                                                combatWaypointSnapshot = null
                                                combatTargetSnapshot = null
                                                combatShotsSnapshot = emptyList()
                                                combatShotsPlayedCount = 0
                                                combatTargetHpSnapshot = null
                                                combatLastDamageSnapshot = 0
                                            }
                                        }
                                    },
                                    onReady = {
                                        val sys = session as? org.oncraft.app.system.SystemSession
                                        val cs = sys?.combatSession
                                        if (sys != null && cs != null) {
                                            cs.setReady(sys.playerShipId, true)
                                            val r = cs.startResolution()
                                            if (r is Result.Failure) {
                                                System.err.println("[Combat] startResolution failed: ${r.error.message}")
                                            }
                                            combatPhaseSnapshot = cs.state.phase
                                        }
                                    },
                                    onEndCombat = {
                                        val sys = session as? org.oncraft.app.system.SystemSession
                                        val cs = sys?.combatSession
                                        if (cs != null && cs.state.isResolving) {
                                            pendingAbort = true
                                        } else {
                                            when (val r = sys?.endCombat()) {
                                                null -> { /* no session */ }
                                                is Result.Success -> {
                                                    combatPhaseSnapshot = null
                                                    combatWaypointSnapshot = null
                                                    combatTargetSnapshot = null
                                                    combatShotsSnapshot = emptyList()
                                                    combatShotsPlayedCount = 0
                                                    combatTargetHpSnapshot = null
                                                    combatLastDamageSnapshot = 0
                                                    autoContinue = false
                                                    pendingAbort = false
                                                }
                                                is Result.Failure -> {
                                                    System.err.println("[Combat] endCombat rejected: ${r.error.message}")
                                                }
                                            }
                                        }
                                    },
                                )
                                if (paused) {
                                    Text(
                                        text = "PAUSED",
                                        color = Color(0xFFFFC107),
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 80.dp)
                                    )
                                }
                                }
                            } else {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Failed to load system: ${s.systemId}", color = Color.Red)
                                }
                            }
                        }
                        is Screen.Planet -> {
                            val planetState by produceState<PlanetUiState>(initialValue = PlanetUiState.Loading) {
                                value = when (val r = root.domain.galaxyEngine.currentCelestialBody()) {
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
                                                when (val r = root.domain.galaxyEngine.takeOff()) {
                                                    is Result.Success -> {
                                                        currentPlanetId = null
                                                        currentParentPlanetId = null
                                                        currentFacilityId = null
                                                        playerRefresh++
                                                        val sysId = r.value.currentSystemId
                                                        // c.3.2: 1 час за взлёт (симметрично посадке).
                                                        if (sysId.isNotBlank()) {
                                                            (root.session.sessionLoader(sysId) as? org.oncraft.app.system.SystemSession)?.let { sysS ->
                                                                sysS.time = sysS.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
                                                                hudTimeTick = sysS.gameTime.tick
                                                                paused = true
                                                            }
                                                            takeoffProgress = 0f
                                                            takeoffActive = true
                                                            navigateTo(Screen.System(sysId))
                                                        } else {
                                                            System.err.println("[TakeOff] currentSystemId is blank, fallback to Galaxy")
                                                            navigateTo(Screen.Galaxy)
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
                                                val r = root.domain.galaxyEngine.enterFacility(facilityId)
                                                when (r) {
                                                    is Result.Success -> {
                                                        navigateTo(Screen.Facility(facilityId))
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
                                value = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                            }
                            val planetId = galaxyState?.currentPlanetId
                            val systemId = galaxyState?.currentSystemId

                            val planetResult by produceState<CelestialBody?>(initialValue = null) {
                                value = when (val r = root.domain.galaxyEngine.currentCelestialBody()) {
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
                                        // TD-21.6-e: auto-open hub-диалога при первом входе.
                                        val hubDialogueId = facility.hubDialogueId
                                        val hubNpcId = facility.hubNpcId
                                        LaunchedEffect(s.facilityId) {
                                            // TD-21.6-f: auto-open hub-диалога через оверлей (без navigateTo).
                                            // lastHubFacilityId защищает от повторного открытия.
                                            if (hubDialogueId != null && lastHubFacilityId != s.facilityId) {
                                                lastHubFacilityId = s.facilityId
                                                currentFacilityId = s.facilityId
                                                activeDialogueOverlay = hubDialogueId to (hubNpcId ?: "dispatcher")
                                            }
                                        }
                                        val log = root.domain.missionEngine.log()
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
                                        val availableMissions = root.domain.missionEngine.availableAt(
                                            systemId = systemId ?: "",
                                            planetId = planetId ?: "",
                                            facilityId = facility.id,
                                            progress = progress
                                        )
                                        val storyMissions = availableMissions.filter { it.isStory }

                                        // Available quests here
                                        val allQuests = root.content.questIndexSource.scan(currentLanguage)
                                        val context = org.oncraft.quest.model.QuestTriggerContext(
                                            systemId = systemId,
                                            planetId = planetId,
                                            facilityId = facility.id,
                                            npcId = null
                                        )
                                        val availableQuests = allQuests.filter { q ->
                                            q.triggers.isEmpty() || q.triggers.any { it.matches(context) }
                                        }

                                        Box(modifier = Modifier.fillMaxSize()) {
                                        FacilityScreen(
                                            facility = facility,
                                            body = pr,
                                            readyToTurnIn = readyToTurnIn,
                                            objectiveHere = objectiveHere,
                                            totalTasksCount = storyMissions.size + availableQuests.size,
                                            onTalk = {
                                                currentFacilityId = s.facilityId
                                                // TD-21.6-f: hub-диалог — через overlay (как auto-open).
                                                val hubDialogueId = facility.hubDialogueId
                                                val hubNpcId = facility.hubNpcId
                                                if (hubDialogueId != null) {
                                                    activeDialogueOverlay = hubDialogueId to (hubNpcId ?: "dispatcher")
                                                } else if (s.facilityId.contains("bar", ignoreCase = true)) {
                                                    // TD-21: BAR → barkeeper (через Screen.Dialogue, остаётся fallback).
                                                    navigateTo(Screen.Dialogue("barkeeper_greeting", "barkeeper"))
                                                } else {
                                                    // TD-21: остальные → ship computer tutorial.
                                                    navigateTo(Screen.Dialogue("tutorial_intro", "local_player"))
                                                }
                                            },
                                            onTasks = {
                                                currentFacilityId = s.facilityId
                                                navigateTo(Screen.TasksList(s.facilityId))
                                            },
                                            onMarket = if (facility.type == FacilityType.MARKET) {
                                                { navigateTo(Screen.Market(facility.id, returnTo = s)) }
                                            } else null,
                                            onTurnIn = { missionId ->
                                                scope.launch {
                                                    // ВАЖНО: найти активную миссию ДО complete — она удалится
                                                    val activeBefore = root.domain.missionEngine.log().findActive(missionId)
                                                    val missionToComplete = activeBefore?.mission

                                                    val completeResult = root.domain.missionEngine.complete(missionId)
                                                    when (completeResult) {
                                                        is Result.Success -> {
                                                            val ps = (root.session.playerEngine.current() as? Result.Success)?.value as? org.oncraft.player.model.PlayerState.Active
                                                            if (ps != null) {
                                                                root.session.playerEngine.restore(ps.withMissionLog(completeResult.value))

                                                                if (missionToComplete != null) {
                                                                    val reward = missionToComplete.reward
                                                                    System.err.println("[Mission] turn in '$missionId': reward=${reward.credits}cr, items=${reward.items.size}, rep=${reward.reputation.size}")
                                                                    if (reward.credits > 0) {
                                                                        val cr = root.session.playerEngine.addCredits(reward.credits)
                                                                        if (cr is Result.Failure) System.err.println("[Mission] addCredits failed: ${cr.error.message}")
                                                                    }
                                                                    reward.reputation.forEach { (f, d) ->
                                                                        val rr = root.session.playerEngine.addReputation(f, d)
                                                                        if (rr is Result.Failure) System.err.println("[Mission] addReputation failed: ${rr.error.message}")
                                                                    }
                                                                    reward.items.forEach { item ->
                                                                        val ri = root.session.playerEngine.addItem(item, 1)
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
                                                    root.domain.galaxyEngine.exitFacility()
                                                    currentFacilityId = null
                                                    if (planetId != null) navigateTo(Screen.Planet(planetId))
                                                    else navigateTo(Screen.Galaxy)
                                                }
                                            },
                                            messages = messages
                                        )

                                        // TD-21.6-f: inline hub-диалог поверх Facility.
                                        activeDialogueOverlay?.let { (dlgId, npc) ->
                                            DialogueHost(
                                                dialogueId = dlgId,
                                                npcId = npc,
                                                root = root,
                                                messages = messages,
                                                player = player,
                                                sessionId = dialogueSessionId,
                                                tick = dialogueTick,
                                                scope = scope,
                                                onSessionCreated = { dialogueSessionId = it },
                                                onSessionCleared = {
                                                    dialogueSessionId = null
                                                    activeDialogueOverlay = null
                                                },
                                                onTickAdvance = { dialogueTick++ },
                                                onPlayerRefresh = { playerRefresh++ },
                                                onBack = {
                                                    // Закрытие оверлея — просто снимаем, без navigateTo.
                                                    activeDialogueOverlay = null
                                                },
                                            )
                                        }
                                        }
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
                            DialogueHost(
                                dialogueId = s.dialogueId,
                                npcId = s.npcId,
                                root = root,
                                messages = messages,
                                player = player,
                                sessionId = dialogueSessionId,
                                tick = dialogueTick,
                                scope = scope,
                                onSessionCreated = { dialogueSessionId = it },
                                onSessionCleared = { dialogueSessionId = null },
                                onTickAdvance = { dialogueTick++ },
                                onPlayerRefresh = { playerRefresh++ },
                                onBack = {
                                    val fid = currentFacilityId ?: ""
                                    if (fid.isNotBlank()) {
                                        navigateTo(Screen.Facility(fid))
                                    } else {
                                        navigateTo(Screen.Planet(currentPlanetId ?: ""))
                                    }
                                },
                            )
                        }
                        is Screen.TasksList -> {
                            // c.11.1: suspend-вызовы через produceState.
                            val tasksData by produceState<TasksData?>(initialValue = null, screen, missionTick, playerRefresh) {
                                val gs = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                                val allQ = root.content.questIndexSource.scan(currentLanguage)
                                val qctx = org.oncraft.quest.model.QuestTriggerContext(
                                    systemId = gs?.currentSystemId,
                                    planetId = gs?.currentPlanetId,
                                    facilityId = s.facilityId,
                                    npcId = null
                                )
                                val availQ = allQ.filter { q ->
                                    q.triggers.isEmpty() || q.triggers.any { it.matches(qctx) }
                                }
                                val p = (root.session.playerEngine.current() as? Result.Success)?.value as? org.oncraft.player.model.PlayerState.Active
                                val prog = org.oncraft.mission.engine.PlayerProgress(
                                    completedMissionIds = p?.missionLog?.completed?.map { it.mission.id }?.toSet() ?: emptySet()
                                )
                                val availM = root.domain.missionEngine.availableAt(
                                    systemId = gs?.currentSystemId ?: "",
                                    planetId = gs?.currentPlanetId ?: "",
                                    facilityId = s.facilityId,
                                    progress = prog
                                )
                                // TD-21: не показывать missions, у которых уже есть Activity с тем же id.
                                val activityIds = root.registry.activity.ids()
                                val availMFiltered = availM.filter { it.id !in activityIds }
                                // TD-21: активные Activities
                                val p2 = (root.session.playerEngine.current() as? Result.Success)
                                    ?.value as? org.oncraft.player.model.PlayerState.Active
                                val activitiesState = p2?.activities ?: org.oncraft.activity.model.ActivityState.EMPTY
                                val activeActivities = activitiesState.active.values.mapNotNull { active ->
                                    val activity = root.registry.activity.get(active.activityId) ?: return@mapNotNull null
                                    org.oncraft.activity.model.ActivityMeta(activity, active)
                                }
                                value = TasksData(
                                    quests = availQ,
                                    story = availMFiltered.filter { it.isStory },
                                    lore = availMFiltered.filter { it.isLore },
                                    work = availMFiltered.filter { it.isContract },
                                     activeActivities = activeActivities,
                                 )
                            }

                            val td = tasksData
                            if (td == null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                            } else {
                            TasksScreen(
                                quests = td.quests,
                                storyMissions = td.story,
                                loreMissions = td.lore,
                                workMissions = td.work,
                                activeActivities = td.activeActivities,
                                onQuestClick = { fileName ->
                                    navigateTo(Screen.Quest(s.facilityId, fileName, returnTo = s))
                                },
                                onMissionClick = { missionId ->
                                    navigateTo(Screen.TaskMission(s.facilityId, missionId))
                                },
                                onActivityClick = { activityId ->
                                    navigateTo(Screen.ActivityDetail(s.facilityId, activityId, returnTo = s))
                                },
                                onActivityTrackToggle = { activityId ->
                                    scope.launch {
                                        root.session.activitySlices.toggleTracked(activityId)
                                        // TD-21.6-d: UI обновится через PlayerStateChangedEvent
                                    }
                                },
                                onActivityView = { activityId ->
                                    navigateTo(Screen.ActivityDetail(s.facilityId, activityId, returnTo = s))
                                },
                                onBack = {
                                    if (s.facilityId.isNotBlank()) {
                                        navigateTo(Screen.Facility(s.facilityId))
                                    } else {
                                        // Из HUD — возврат в космос.
                                        scope.launch {
                                            val gs = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                                            val sysId = gs?.currentSystemId
                                            if (sysId != null) {
                                                navigateTo(Screen.System(sysId))
                                            } else {
                                                navigateTo(Screen.Galaxy)
                                            }
                                        }
                                    }
                                },
                                messages = messages
                            )
                            }
                        }
                        is Screen.Market -> {
                            val galaxyState by produceState<org.oncraft.galaxy.model.GalaxyState?>(initialValue = null) {
                                value = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                            }
                            val planetResult by produceState<CelestialBody?>(initialValue = null) {
                                value = when (val r = root.domain.galaxyEngine.currentCelestialBody()) {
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
                                    val market = root.registry.market[s.facilityId]
                                    if (facility == null || market == null) {
                                        System.err.println("[Market] no market for facility=${s.facilityId}, back to ${s.returnTo}")
                                        LaunchedEffect(s) { navigateTo(s.returnTo) }
                                    } else {
                                        val playerState = player

                                        val buyOffersByTab = remember(market) {
                                            market.tabs.associate { tab ->
                                                tab.id to tab.offers.map { offer ->
                                                    BuyOffer(
                                                        templateId  = offer.templateId,
                                                        displayName = offer.templateId,
                                                        abbr        = if (offer.kind == MarketKind.MODULE)
                                                                          moduleAbbr(offer.templateId) +
                                                                          moduleTier(offer.templateId)
                                                                      else "",
                                                        kind        = offer.kind,
                                                        unitPrice   = offer.price,
                                                        stock       = offer.stock,
                                                    )
                                                }
                                            }
                                        }

                                        val sellables = remember(playerState, market) {
                                            val player = playerState ?: return@remember emptyList<SellableEntry>()
                                            val allOffers = market.tabs.flatMap { it.offers }
                                            val offeredIds = allOffers.map { it.templateId }.toSet()
                                            player.inventory.all()
                                                .filter { it.templateId in offeredIds }
                                                .map { item ->
                                                    val offer = allOffers.firstOrNull { it.templateId == item.templateId }
                                                    SellableEntry(
                                                        instanceId  = item.id,
                                                        displayName = item.templateId,
                                                        abbr        = "",
                                                        qty         = item.count,
                                                        unitPrice   = ((offer?.price ?: 0L) * market.sellMultiplier).roundToLong(),
                                                    )
                                                }
                                        }

                                        MarketScreen(
                                            facilityName   = facility.name,
                                            messages       = messages,
                                            market         = market,
                                            credits        = playerState?.credits ?: 0L,
                                            buyOffersByTab = buyOffersByTab,
                                            sellables      = sellables,
                                            onBuy = { id, q ->
                                                scope.launch {
                                                    val r = root.session.marketSlices.buy(s.facilityId, id, q)
                                                    if (r !is BuyResult.Success) {
                                                        System.err.println("[Market] buy failed: $r")
                                                    }
                                                }
                                            },
                                            onSell = { id, q ->
                                                scope.launch {
                                                    val r = root.session.marketSlices.sell(s.facilityId, id, q)
                                                    if (r !is SellResult.Success) {
                                                        System.err.println("[Market] sell failed: $r")
                                                    }
                                                }
                                            },
                                            onBack = { navigateTo(s.returnTo) },
                                        )
                                    }
                                }
                            }
                        }
                        is Screen.TaskMission -> {
                            val mId = s.missionId
                            val mission = root.registry.mission.get(mId)
                            MissionScreen(
                                available = if (mission != null) listOf(mission) else emptyList(),
                                active = root.domain.missionEngine.log().active,
                                completed = root.domain.missionEngine.log().completed,
                                showAvailable = true,
                                onAccept = { missionId ->
                                    scope.launch {
                                        val p = (root.session.playerEngine.current() as? Result.Success)?.value
                                        if (p is org.oncraft.player.model.PlayerState.Active) {
                                            val prog = org.oncraft.mission.engine.PlayerProgress(
                                                completedMissionIds = p.missionLog.completed.map { it.mission.id }.toSet()
                                            )
                                            val r = root.domain.missionEngine.accept(missionId, prog)
                                            if (r is Result.Success) {
                                                root.session.playerEngine.restore(p.withMissionLog(r.value))
                                                playerRefresh++
                                                missionTick++
                                            } else if (r is Result.Failure) {
                                                System.err.println("[Mission] accept failed: ${r.error.message}")
                                            }
                                        }
                                    }
                                },
                                onBack = { navigateTo(Screen.TasksList(s.facilityId)) },
                                messages = messages
                            )
                        }
                        is Screen.ActivityDetail -> {
                            val activityId = s.activityId
                            val facilityId = s.facilityId

                            // TD-21: используем existing produceState `player` (line ~188).
                            // Он уже триггерится на playerRefresh.
                            val activity = root.registry.activity.get(activityId)
                            val activeActivity = player?.activities?.active?.get(activityId)

                            ActivityDetailScreen(
                                activity = activity,
                                active = activeActivity,
                                // TD-21.6-d: readOnly только для non-repeatable completed.
                                // AVAILABLE (repeatable completed) → НЕ readOnly → кнопка "Принять" доступна.
                                readOnly = player?.activities?.isActive(activityId) != true &&
                                           player?.activities?.isCompleted(activityId) == true &&
                                           activity?.repeatable != true,
                                onAccept = {
                                    scope.launch {
                                        root.session.activitySlices.accept(activityId)
                                        // TD-21.6-d: UI обновится через PlayerStateChangedEvent
                                        // TD-21.6-d Bug #1: не навигируем — остаёмся на Detail,
                                        // activity уже tracked, игрок видит её в HUD.
                                    }
                                },
                                onAbandon = {
                                    scope.launch {
                                        root.session.activitySlices.abandon(activityId)
                                        // TD-21.6-d: UI обновится через PlayerStateChangedEvent
                                        navigateTo(s.returnTo)
                                    }
                                },
                                onToggleTracked = {
                                    scope.launch {
                                        root.session.activitySlices.toggleTracked(activityId)
                                        // TD-21.6-d: UI обновится через PlayerStateChangedEvent
                                    }
                                },
                                onCompleteTurnIn = {
                                    scope.launch {
                                        root.session.activitySlices.completeTurnIn(activityId)
                                        // TD-21.6-d: UI обновится через PlayerStateChangedEvent
                                        navigateTo(s.returnTo)
                                    }
                                },
                                onBack = { navigateTo(s.returnTo) },
                                messages = messages,
                            )
                        }
                        is Screen.Quest -> {
                            val facilityId = s.facilityId
                            // Загрузить и запустить квест (один раз)
                            LaunchedEffect(s.fileName, currentLanguage) {
                                // При смене языка — сбросить и перезагрузить
                                questLoadedQuestId = null
                                questError = null
                                val loadResult = root.content.questSource.load(s.fileName)
                                if (loadResult is Success) {
                                    val startResult = root.domain.questEngine.start(loadResult.value)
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
                                val r = root.domain.questEngine.current()
                                value = if (r is Success) r.value else null
                            }
                            val transitions by produceState<List<org.oncraft.quest.model.Transition>>(initialValue = emptyList(), questTick) {
                                val r = root.domain.questEngine.availableTransitions()
                                value = if (r is Success) r.value ?: emptyList() else emptyList()
                            }
                            // TD-21 fix: currentQuest reactive, иначе спиннер зависает
                            val currentQuest by produceState<org.oncraft.quest.model.Quest?>(
                                initialValue = null, questTick
                            ) {
                                value = root.domain.questEngine.currentQuestSync()
                            }

                            if (questError != null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Quest error:", color = Color.Red, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(8.dp))
                                        Text(questError!!, color = Color.Red, fontSize = 12.sp)
                                        Spacer(Modifier.height(16.dp))
                                        SoundButton(onClick = { 
                                            questError = null
                                            questLoadedQuestId = null
                                            navigateTo(Screen.Facility(facilityId))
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
                                val location = currentQuest!!.locations[questState!!.currentLocationId]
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
                                        questTitle = currentQuest!!.title,
                                        location = location,
                                        availableTransitions = transitions,
                                        parameters = questState!!.parameters,
                                        questStatus = status,
                                        onTransitionClick = { transitionId ->
                                            scope.launch {
                                                val r = root.domain.questEngine.choose(transitionId)
                                                if (r is Success) {
                                                    questTick++
                                                } else if (r is Failure) {
                                                    System.err.println("[Quest] choose failed: ${r.error.message}")
                                                }
                                            }
                                        },
                                        onClose = {
                                            questLoadedQuestId = null
                                            navigateTo(s.returnTo)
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
                                value = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                            }

                            val progress by produceState<org.oncraft.mission.engine.PlayerProgress>(
                                initialValue = org.oncraft.mission.engine.PlayerProgress.EMPTY
                            ) {
                                val ps = (root.session.playerEngine.current() as? Result.Success)?.value as? PlayerState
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
                                    val result = root.domain.missionEngine.availableAt(
                                        systemId = sid,
                                        planetId = pid,
                                        facilityId = fid,
                                        progress = prog
                                    )
                                    // TD-21: не показывать missions, у которых уже есть Activity с тем же id.
                                    val activityIds = root.registry.activity.ids()
                                    value = result.filter { it.id !in activityIds }
                                }
                            }

                            val log by produceState<org.oncraft.mission.model.MissionLog>(
                                initialValue = org.oncraft.mission.model.MissionLog.EMPTY, missionTick
                            ) {
                                value = root.domain.missionEngine.log()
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
                                        val r = root.domain.missionEngine.accept(missionId, prog)
                                        if (r is Success) {
                                            val updatedPlayer = (root.session.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
                                                ?: return@launch
                                            val updated = updatedPlayer.withMissionLog(r.value)
                                            root.session.playerEngine.restore(updated)
                                            missionTick++
                                        }
                                    }
                                },
                                onBack = { navigateTo(s.returnTo) },
                                messages = messages
                            )
                        }
                        is Screen.Ship -> {
                            // TD-52 Ф2: live ship из player (mutableState), не snapshot.
                            val ship = player?.activeShip
                            if (ship == null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Ship not found", color = Color.Red)
                                }
                            } else {
                                val modules = root.registry.module.all().associateBy { it.id }
                                ShipScreen(
                                    ship = ship,
                                    modules = modules,
                                    inventory = player?.inventory ?: org.oncraft.inventory.model.Inventory.EMPTY,
                                    onInstall = { slotIndex, instanceId ->
                                        scope.launch {
                                            val ps = (root.session.playerEngine.current() as? Result.Success)
                                                ?.value as? PlayerState.Active ?: return@launch
                                            val curShip = ps.activeShip ?: return@launch
                                            val item = ps.inventory.find(instanceId) ?: return@launch

                                            // TD-22-fix: не перезаписывать занятый слот.
                                            val targetSlot = curShip.slots.firstOrNull { it.index == slotIndex } ?: return@launch
                                            if (targetSlot.locked || !targetSlot.isEmpty) return@launch
                                            val moduleBp = root.registry.module.get(item.templateId) ?: return@launch
                                            if (moduleBp.type != targetSlot.type) return@launch

                                            // TD-52 Ф2c-simple: уменьшаем стак на 1, в слот — templateId.
                                            // Никаких singles: inventory стакается автоматически.
                                            val newInv = ps.inventory.reduceInstance(instanceId, 1)

                                            // TD-22-fix: rollback — reduceInstance может быть no-op.
                                            if (newInv.slots.size == ps.inventory.slots.size &&
                                                ps.inventory.slots[instanceId]?.count == newInv.slots[instanceId]?.count
                                            ) return@launch

                                            val newSlots = curShip.slots.map {
                                                if (it.index == slotIndex) it.withModule(item.templateId) else it
                                            }
                                            val newShip = org.oncraft.app.ship.ShipStatsRecomputer.recompute(
                                                ship = curShip,
                                                newSlots = newSlots,
                                                modules = root.registry.module,
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate
                                            )
                                            val newState = ps.copy(
                                                ships = ps.ships.filter { it.id != curShip.id } + newShip,
                                                activeShipId = curShip.id,
                                                inventory = newInv,
                                                version = ps.version + 1,
                                            )
                                            root.session.playerEngine.restore(newState)
                                        }
                                    },
                                    onUninstall = { slotIndex ->
                                        scope.launch {
                                            val ps = (root.session.playerEngine.current() as? Result.Success)
                                                ?.value as? PlayerState.Active ?: return@launch
                                            val curShip = ps.activeShip ?: return@launch
                                            val slot = curShip.slots.firstOrNull { it.index == slotIndex }
                                                ?: return@launch

                                            val templateId = slot.moduleId ?: return@launch

                                            // TD-52 Ф2c-simple: возвращаем в inventory как single.
                                            // add() сам смёржит со стаком через canStackWith.
                                            val newId = "inst-${templateId}-${System.currentTimeMillis()}"
                                            val newInv = ps.inventory.add(
                                                org.oncraft.item.model.ItemInstance.single(newId, templateId)
                                            )

                                            val newSlots = curShip.slots.map {
                                                if (it.index == slotIndex) it.cleared() else it
                                            }
                                            val newShip = org.oncraft.app.ship.ShipStatsRecomputer.recompute(
                                                ship = curShip,
                                                newSlots = newSlots,
                                                modules = root.registry.module,
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate
                                            )
                                            val newState = ps.copy(
                                                ships = ps.ships.filter { it.id != curShip.id } + newShip,
                                                activeShipId = curShip.id,
                                                inventory = newInv,
                                                version = ps.version + 1,
                                            )
                                            root.session.playerEngine.restore(newState)
                                        }
                                    },
                                    onSwap = { slotIndex, newInstanceId ->
                                        scope.launch {
                                            val ps = (root.session.playerEngine.current() as? Result.Success)
                                                ?.value as? PlayerState.Active ?: return@launch
                                            val curShip = ps.activeShip ?: return@launch
                                            val slot = curShip.slots.firstOrNull { it.index == slotIndex } ?: return@launch
                                            val oldTemplateId = slot.moduleId ?: return@launch
                                            val newItem = ps.inventory.find(newInstanceId) ?: return@launch

                                            // TD-52 Ф2c-swap: атомарная замена.
                                            // 1. Старый модуль → в inventory (add, merge сам смёржит).
                                            val oldId = "inst-${oldTemplateId}-${System.currentTimeMillis()}"
                                            val withOld = ps.inventory.add(
                                                org.oncraft.item.model.ItemInstance.single(oldId, oldTemplateId)
                                            )

                                            // TD-52 Ф2d-swap-fix: reduceInstance должен реально уменьшить
                                            // inventory. Если после merge инстанс исчез (count ушёл в 0) —
                                            // проверяем, что inventory изменился. Иначе swap невалиден.
                                            val newInv = withOld.reduceInstance(newInstanceId, 1)
                                            if (newInv.slots.size == withOld.slots.size &&
                                                withOld.slots[newInstanceId]?.count == newInv.slots[newInstanceId]?.count
                                            ) {
                                                // reduce no-op — новый модуль не найден после merge.
                                                // Откатываем изменения: возвращаемся к исходному inventory.
                                                return@launch
                                            }

                                            // 2. Слот = templateId нового модуля.
                                            val newSlots = curShip.slots.map {
                                                if (it.index == slotIndex) it.withModule(newItem.templateId) else it
                                            }
                                            val newShip = org.oncraft.app.ship.ShipStatsRecomputer.recompute(
                                                ship = curShip,
                                                newSlots = newSlots,
                                                modules = root.registry.module,
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate
                                            )
                                            val newState = ps.copy(
                                                ships = ps.ships.filter { it.id != curShip.id } + newShip,
                                                activeShipId = curShip.id,
                                                inventory = newInv,
                                                version = ps.version + 1,
                                            )
                                            root.session.playerEngine.restore(newState)
                                        }
                                    },
                                    onMoveModule = { fromIndex, toIndex ->
                                        scope.launch {
                                            val ps = (root.session.playerEngine.current() as? Result.Success)
                                                ?.value as? PlayerState.Active ?: return@launch
                                            val curShip = ps.activeShip ?: return@launch
                                            val fromSlot = curShip.slots.firstOrNull { it.index == fromIndex }
                                                ?: return@launch
                                            val toSlot = curShip.slots.firstOrNull { it.index == toIndex }
                                                ?: return@launch

                                            // TD-52 Ф2d-ext: move (to пусто) или swap (оба заняты).
                                            val fromTemplate = fromSlot.moduleId ?: return@launch
                                            val newSlots = if (toSlot.isEmpty) {
                                                // Move.
                                                curShip.slots.map {
                                                    when (it.index) {
                                                        fromIndex -> it.cleared()
                                                        toIndex -> it.withModule(fromTemplate)
                                                        else -> it
                                                    }
                                                }
                                            } else {
                                                // Swap.
                                                val toTemplate = toSlot.moduleId ?: return@launch
                                                curShip.slots.map {
                                                    when (it.index) {
                                                        fromIndex -> it.withModule(toTemplate)
                                                        toIndex -> it.withModule(fromTemplate)
                                                        else -> it
                                                    }
                                                }
                                            }

                                            val newShip = org.oncraft.app.ship.ShipStatsRecomputer.recompute(
                                                ship = curShip,
                                                newSlots = newSlots,
                                                modules = root.registry.module,
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate
                                            )
                                            val newState = ps.copy(
                                                ships = ps.ships.filter { it.id != curShip.id } + newShip,
                                                activeShipId = curShip.id,
                                                version = ps.version + 1,
                                            )
                                            root.session.playerEngine.restore(newState)
                                        }
                                    },
                                    onUnlock = { slotIndex ->
                                        scope.launch {
                                            val ps = (root.session.playerEngine.current() as? Result.Success)
                                                ?.value as? PlayerState.Active ?: return@launch
                                            val curShip = ps.activeShip ?: return@launch
                                            val slot = curShip.slots.firstOrNull { it.index == slotIndex }
                                                ?: return@launch
                                            val cost = slot.unlockCost ?: return@launch

                                            // TD-52 Ф3: трата кредитов на разблокировку.
                                            val spendResult = root.session.playerEngine.spendCredits(cost)
                                            if (spendResult is Result.Success) {
                                                val newState = (spendResult.value as? PlayerState.Active)
                                                    ?: return@launch
                                                val newSlots = curShip.slots.map { s ->
                                                    if (s.index == slotIndex) {
                                                        s.copy(locked = false, unlockCost = null)
                                                    } else {
                                                        s
                                                    }
                                                }
                                                val newShip = org.oncraft.app.ship.ShipStatsRecomputer.recompute(
                                                    ship = curShip,
                                                    newSlots = newSlots,
                                                    modules = root.registry.module,
                                                    baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate
                                                )
                                                val finalState = newState.copy(
                                                    ships = newState.ships.filter { it.id != curShip.id } + newShip,
                                                    activeShipId = curShip.id,
                                                    version = newState.version + 1,
                                                )
                                                root.session.playerEngine.restore(finalState)
                                                unlockError = null
                                            } else {
                                                unlockError = "Мало кредитов: нужно $cost"
                                            }
                                        }
                                    },
                                    unlockError = unlockError,
                                    onBack = { navigateTo(s.returnTo) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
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
