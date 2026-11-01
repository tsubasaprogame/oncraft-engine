package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
import org.oncraft.ui.desktop.theme.OnCraftTheme
import org.oncraft.activity.model.Chat
import org.oncraft.activity.model.ChatMessage
import org.oncraft.app.slices.root.*
import org.oncraft.core.errors.Result
import org.oncraft.core.errors.Result.Failure
import org.oncraft.core.errors.Result.Success
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.player.model.PlayerState
import org.oncraft.dialogue.model.DialogueAction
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
import org.oncraft.audio.AudioLifecycle
import org.oncraft.event.model.EventListener
import org.oncraft.ui.desktop.dialogue.DialogueHost
import org.oncraft.ui.desktop.input.cameraKeySignal
import org.oncraft.ui.desktop.input.installKeyboardDispatcher
import org.oncraft.ui.desktop.input.spaceAbortSignal
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.state.AppState
import org.oncraft.ui.desktop.state.GalaxyLoadState
import org.oncraft.ui.desktop.state.PlanetUiState
import org.oncraft.ui.desktop.state.TasksData
import org.oncraft.event.model.PlayerStateChangedEvent
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.session.api.FlightSession
import org.oncraft.app.save.sections.InstanceSaveSection
import org.oncraft.world.model.PersistentInstance
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Path
import java.nio.file.Paths
import org.oncraft.activity.engine.QuestLogBuilder
import org.oncraft.activity.engine.FinaleResolver
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.StepPhase
import org.oncraft.activity.model.FinaleType

/**
 * INVENTORY-ROADMAP шаг 2: шаблон корабля игрока, от которого считается база статов
 * при пересчёте лоадаута. Раньше строка была продублирована в пяти UI-callback'ах.
 */
private const val STARTER_SHIP_TEMPLATE = "starter_ship"

fun main() = AudioLifecycle.run(
    install = org.oncraft.audio.openal.OpenAlBootstrap::install,
    block = ::runComposeApplication,
)

private fun runComposeApplication() {
    application {
        val windowState = rememberWindowState(
            size = DpSize(1400.dp, 900.dp),
            position = WindowPosition(Alignment.Center)
        )
        Window(
            onCloseRequest = {
                AudioEngine.close()
                exitApplication()
            },
            title = "OnCraft",
            state = windowState
        ) {
        LaunchedEffect(window) {
            installKeyboardDispatcher()
        }
        OnCraftTheme {
            val appState by produceState<AppState>(initialValue = AppState.Loading) {
                value = try {
                    val root = RootSlices.bootstrap(emptyArray())

                    // TD-83: save system for UI-desktop
                    val saveDir = Paths.get(System.getProperty("oncraft.saves.dir") ?: "saves")
                    val saveRegistry = SaveRegistry().apply {
                        register(InstanceSaveSection(root.session.instanceRegistry))
                    }
                    val gameSaveService = GameSaveService(
                        saveDir = saveDir,
                        registry = saveRegistry,
                        playerNameProvider = { "Ranger" },
                        migrator = SaveMigrator(emptyList(), SaveFormat.CURRENT_VERSION)
                    )

                    val onSave: (String) -> Unit = { slot: String ->
                        when (val result = gameSaveService.save(slot)) {
                            is Success -> println("[UI-Desktop] Saved to $slot: ${result.value}")
                            is Failure -> System.err.println("[UI-Desktop] Save failed: ${result.error.message}")
                        }
                    }
                    val onLoad: (String) -> Unit = { slot: String ->
                        when (val result = gameSaveService.load(slot)) {
                            is Success -> {
                                val sections = result.value.sections
                                val sectionMapper = com.fasterxml.jackson.databind.ObjectMapper()
                                    .registerModule(KotlinModule.Builder().build())
                                    .configure(
                                        com.fasterxml.jackson.databind.DeserializationFeature
                                            .FAIL_ON_UNKNOWN_PROPERTIES,
                                        false,
                                    )
                                val restored = mutableListOf<String>()

                                // Инстансы — сначала: от них зависят корабли в системах.
                                sections["instances"]?.takeIf { !it.isNull }?.let { node ->
                                    val instances = sectionMapper
                                        .treeToValue(node, Array<PersistentInstance>::class.java)
                                        .toList()
                                    root.session.instanceRegistry.load(instances)
                                    // Clear session cache so next system visit rebuilds
                                    // SystemState.ships from restored instanceRegistry
                                    root.session.sessionCache.clear()
                                    restored += "instances(${instances.size})"
                                }

                                // Игрок: кредиты, инвентарь, флаги, квесты, группа.
                                // Без этого загрузка давала нового игрока с нулём
                                // кредитов и пустым инвентарём — сейв писал секцию,
                                // но её никто не читал.
                                sections["player"]?.takeIf { !it.isNull }?.let { node ->
                                    runCatching {
                                        val state = sectionMapper.treeToValue(
                                            node,
                                            PlayerState::class.java,
                                        )
                                        kotlinx.coroutines.runBlocking {
                                            root.session.playerEngine.restore(state)
                                        }
                                        restored += "player"
                                    }.onFailure {
                                        System.err.println(
                                            "[UI-Desktop] player restore failed: ${it.message}",
                                        )
                                    }
                                }

                                // Галактика и мультиплеер пишутся в сейв — значит должны и читаться.
                                sections["galaxy"]?.takeIf { !it.isNull }?.let { node ->
                                    runCatching {
                                        val state = sectionMapper.treeToValue(
                                            node,
                                            org.oncraft.galaxy.model.GalaxyState::class.java,
                                        )
                                        kotlinx.coroutines.runBlocking {
                                            when (val loaded = root.content.galaxySource.load()) {
                                                is Result.Success ->
                                                    root.domain.galaxyEngine.restore(loaded.value, state)
                                                is Result.Failure -> Unit
                                            }
                                        }
                                        restored += "galaxy"
                                    }.onFailure {
                                        System.err.println(
                                            "[UI-Desktop] galaxy restore failed: ${it.message}",
                                        )
                                    }
                                }

                                sections["multiplayer"]?.takeIf { !it.isNull }?.let { node ->
                                    runCatching {
                                        val state = sectionMapper.treeToValue(
                                            node,
                                            org.oncraft.multiplayer.model.MultiplayerState::class.java,
                                        )
                                        kotlinx.coroutines.runBlocking {
                                            root.domain.multiplayerEngine.restore(state)
                                        }
                                        restored += "multiplayer"
                                    }.onFailure {
                                        System.err.println(
                                            "[UI-Desktop] multiplayer restore failed: ${it.message}",
                                        )
                                    }
                                }

                                println("[UI-Desktop] Loaded sections: ${restored.joinToString()}")
                                if (restored.isEmpty()) {
                                    System.err.println(
                                        "[UI-Desktop] Save '$slot' has no restorable sections",
                                    )
                                }
                            }
                            is Failure ->
                                System.err.println("[UI-Desktop] Load failed: ${result.error.message}")
                        }
                    }

                    val hasSave = gameSaveService.listSaves().isNotEmpty()
                    AppState.Ready(root, onSave, onLoad, hasSave)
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
}

internal class UiGameLoop(
    tickSource: () -> FlightSession?,
    isPaused: () -> Boolean,
    timeScale: () -> Double,
    private val beforeTick: (FlightSession) -> Unit,
    private val afterTick: (FlightSession) -> Unit,
    private val stopBatch: () -> Boolean = { false },
) {
    private var ranTicks = 0

    private val gameLoop = org.oncraft.app.slices.session.GameLoop(
        tickSource = {
            tickSource()?.let { session ->
                object : FlightSession by session {
                    override fun tick(n: Int): Result<org.oncraft.system.state.SystemState> {
                        if (stopBatch()) return Result.Success(session.state)
                        beforeTick(session)
                        return session.tick(n).also { ranTicks++ }
                    }
                }
            }
        },
        isPaused = isPaused,
        timeScale = timeScale,
        onTick = { session ->
            if (!stopBatch()) afterTick(session)
        },
    )

    fun runOnce(): Int {
        ranTicks = 0
        gameLoop.runOnce()
        return ranTicks
    }
}

private suspend fun <T> runLocationTransition(
    transition: suspend () -> Result<T>,
    onSuccess: (T) -> Unit,
    onFailure: (String) -> Unit,
) {
    when (val result = transition()) {
        is Result.Success -> onSuccess(result.value)
        is Result.Failure -> onFailure(result.error.message ?: "Location transition failed")
    }
}

internal suspend fun completeLandingTransition(
    transitions: org.oncraft.app.slices.session.location.LocationTransitionService,
    targetId: String,
    navState: org.oncraft.ui.desktop.world.NavigationState,
    onSuccess: (org.oncraft.galaxy.model.GalaxyState) -> Unit,
    onFailure: (String) -> Unit,
) = runLocationTransition(
    transition = { transitions.completeLanding(targetId) },
    onSuccess = { state ->
        navState.arriveAt(targetId, navState.pendingLandParentId)
        onSuccess(state)
    },
    onFailure = { message ->
        navState.cancelLanding()
        onFailure(message)
    },
)

internal suspend fun takeoffTransition(
    transitions: org.oncraft.app.slices.session.location.LocationTransitionService,
    navState: org.oncraft.ui.desktop.world.NavigationState,
    onSuccess: (org.oncraft.galaxy.model.GalaxyState) -> Unit,
    onFailure: (String) -> Unit,
) = runLocationTransition(
    transition = { transitions.takeoff() },
    onSuccess = { state ->
        navState.leavePlanet()
        onSuccess(state)
    },
    onFailure = onFailure,
)

internal suspend fun enterFacilityTransition(
    transitions: org.oncraft.app.slices.session.location.LocationTransitionService,
    facilityId: String,
    navState: org.oncraft.ui.desktop.world.NavigationState,
    onSuccess: (org.oncraft.space.model.Facility) -> Unit,
    onFailure: (String) -> Unit,
) = runLocationTransition(
    transition = { transitions.enterFacility(facilityId) },
    onSuccess = { facility ->
        navState.currentFacilityId = facilityId
        onSuccess(facility)
    },
    onFailure = onFailure,
)

internal suspend fun leaveFacilityTransition(
    transitions: org.oncraft.app.slices.session.location.LocationTransitionService,
    navState: org.oncraft.ui.desktop.world.NavigationState,
    onSuccess: (org.oncraft.galaxy.model.GalaxyState) -> Unit,
    onFailure: (String) -> Unit,
) = runLocationTransition(
    transition = { transitions.leaveFacility() },
    onSuccess = { state ->
        navState.currentFacilityId = null
        onSuccess(state)
    },
    onFailure = onFailure,
)

@Composable
private fun OnCraftApp(
    root: RootSlices,
    onSave: (String) -> Unit = {},
    onLoad: (String) -> Unit = {},
    hasSave: Boolean = false
) {
    // TD-74 Шов 3: оболочка приложениѝ (ѝчётчики, флаги, наѝтройки) вынеѝена.
    // Создаётѝѝ ѝ наѝтройками из SettingsStore — читаем один раз при входе.
    val settingsStore = remember { org.oncraft.app.settings.SettingsStore(java.io.File(System.getProperty("oncraft.saves.dir") ?: "saves")) }
    val appState = remember { org.oncraft.ui.desktop.world.AppShellState(settingsStore.load()) }
    val renderState = remember { org.oncraft.ui.desktop.render.RenderState() }
    val cameraState = remember { org.oncraft.ui.desktop.render.CameraState() }
    // Game speed multiplier (0.5x .. 5x). Tick rate is fixed (TickConfig.LOGIC_HZ).
    var timeScale by remember { mutableStateOf(TimeScale.NORMAL) }
    // TODO (TD-15.3): hard-coded until GameState exists (TD-10).
    // Then move to GameState.pausePolicy.
    val pausePolicy = PausePolicy.IN_GAME_ONLY
    var paused by remember { mutableStateOf(true) }
    // TD-74 Шов 3: ѝоѝтоѝние боѝ/мира вынеѝено в отдельный клаѝѝ.
    val worldState = remember { org.oncraft.ui.desktop.world.SystemViewState() }
    var player by remember { mutableStateOf<PlayerState.Active?>(null) }

    LaunchedEffect(Unit) {
        player = (root.session.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
    }
    // c.9.4: crossfade через хелпер navigateTo.
    var screen by remember { mutableStateOf<Screen>(Screen.MainMenu) }
    val screenFade = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // c.9.4: вѝе переходы через navigateTo — двухфазный crossfade.
    val navigateTo: (Screen) -> Unit = { target ->
        if (target != screen) {
            scope.launch {
                try {
                    screenFade.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 200, easing = LinearEasing)
                    )
                    screen = target
                    kotlinx.coroutines.delay(40)
                    screenFade.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                }
            }
        }
    }
    // c.8.2: наѝтройки — перенеѝены в appState (TD-74 Шов 3).

    LaunchedEffect(Unit) {
        org.oncraft.audio.AudioEngine.masterVolume = appState.appSettings.masterVolume
        org.oncraft.audio.AudioEngine.musicSpaceVolume = appState.appSettings.musicSpaceVolume
        org.oncraft.audio.AudioEngine.musicPlanetVolume = appState.appSettings.musicPlanetVolume
        org.oncraft.audio.AudioEngine.uiVolume = appState.appSettings.uiVolume
        org.oncraft.audio.AudioEngine.combatVolume = appState.appSettings.combatVolume
    }
    // TD-21.6-d: live PlayerState updates.
    // Обновлѝем player напрѝмую через scope.launch (Main dispatcher),
    // чтобы Compose гарантированно видел изменение.
    DisposableEffect(Unit) {
        val localPlayerId = root.session.playerEngine.playerId
        val unsub = root.core.eventBus.subscribe(EventListener { event ->
            // TD-21.6-d / TD-35 prep: реагируем только на локального игрока.
            // В коопе ѝобытиѝ удалённых игроков игнорируютѝѝ.
            if (event is PlayerStateChangedEvent && event.playerId == localPlayerId) {
                scope.launch {
                    player = (root.session.playerEngine.current() as? Result.Success)?.value as? PlayerState.Active
                    appState.refreshPlayer()
                }
            }

            // ACTIVITY Фаза 6: подсказка квеста → маркер на карте.
            //
            // Событие несёт намерение, а не команду экрану: карта сама
            // решает, как рисовать. Система сверяется с текущей внутри
            // `showQuestMarker` — маркер в другой системе не поставится.
            if (event is org.oncraft.event.model.QuestHintEvent) {
                val marker = org.oncraft.ui.desktop.world.QuestMarker.from(event)
                if (marker != null) {
                    scope.launch {
                        val gs = (root.domain.galaxyEngine.current() as? Result.Success)?.value
                        if (gs != null) worldState.showQuestMarker(marker, gs.currentSystemId)
                    }
                }
            }

            // Квест закончился — маркер больше неактуален:
            // стрелка к пройденному квесту хуже, чем её отсутствие.
            if (event is org.oncraft.event.model.QuestCompletedEvent ||
                event is org.oncraft.event.model.QuestFailedEvent
            ) {
                worldState.clearQuestMarker()
            }

            // Деталь оторвало — запускаем разлёт.
            //
            // Позицию берём из текущего состояния системы, а не из события:
            // событие несёт факт, но не координаты. Если корабля уже нет
            // (уничтожен в том же тике), обломок просто не появится —
            // это лучше, чем летящий мусор из ниоткуда.
            if (event is org.oncraft.event.model.ModuleDestroyedEvent) {
                worldState.addDebris(
                    org.oncraft.ui.desktop.theme.DebrisFlight(
                        shipId = event.shipId,
                        slotIndex = event.slotIndex,
                        // Тик из события — база детерминизма.
                        // Старые записи без tick дают 0 — разлёт просто
                        // не покажется, вместо того чтобы показаться не там.
                        destroyedAt = event.tick,
                    ),
                )
            }
        })
        onDispose { unsub() }
    }
    val currentSessionForHud by produceState<FlightSession?>(
        initialValue = null,
        screen, appState.playerRefresh
    ) {
        value = try {
            val gs = (root.domain.galaxyEngine.current() as? Result.Success)?.value
            val sysId = gs?.currentSystemId
            sysId?.let { root.session.sessionLoader(it) }
        } catch (e: Exception) { null }
    }

    val gameTimeStr = remember(appState.hudTimeTick, currentSessionForHud) {
        currentSessionForHud?.gameTime?.formattedCalendar()
    }
    // TD-74 Шов 3: ѝоѝтоѝние локации (поѝадка/взлёт/facility) вынеѝено.
    val navState = remember { org.oncraft.ui.desktop.world.NavigationState() }
    // TD-74 Шов 3: ѝоѝтоѝние диалогов/квеѝтов вынеѝено.
    // Имѝ qState — чтобы не конфликтовать ѝ локальной questState из produceState ниже.
    val qState = remember { org.oncraft.ui.desktop.world.QuestDialogueState() }
    var currentLanguage by remember { mutableStateOf(appState.appSettings.language) }
    val messages = remember(currentLanguage) {
        MessagesRegistry.forLocale(currentLanguage)
    }

    LaunchedEffect(Unit) {
        val r = root.domain.galaxyEngine.current()
        if (r is Result.Success) {
            navState.currentPlanetId = r.value.currentPlanetId
        }
    }

    // c.9.5: ѝбраѝываем анимацию landing когда screen РЕНЛЬНО ѝменилѝѝ на планету.
    // До ѝтого момента корабль должен оѝтаватьѝѝ невидимым.
    LaunchedEffect(screen) {
        // TD-230 Phase 3.5: autosave on natural boundaries.
        // Without this the coordinator existed but nothing ever called it.
        runCatching {
            val eventName = when (screen) {
                is Screen.System -> org.oncraft.replay.save.AutoSaveTrigger.Events.SYSTEM_ENTERED
                is Screen.Planet -> org.oncraft.replay.save.AutoSaveTrigger.Events.DOCKED
                is Screen.Facility -> org.oncraft.replay.save.AutoSaveTrigger.Events.DOCKED
                else -> null
            }
            // TD-230 Phase 3.5: на экране планеты/станции systemId в Screen нет,
            // поэтому берём активную сессию из кеша — на этот момент она уже загружена.
            val sys = when (val s = screen) {
                is Screen.System -> root.session.sessionLoader(s.systemId)
                is Screen.Planet, is Screen.Facility ->
                    root.session.sessionCache.all().firstOrNull()
                else -> null
            }
            if (eventName != null && sys != null) {
                if (sys != null) {
                    val ps = (root.session.playerEngine.current() as? Result.Success)
                        ?.value as? PlayerState.Active
                    // Writing to disk must not block a frame: off to IO.
                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                        root.session.autoSaveCoordinator.onEvent(eventName, sys.state, ps)
                    }
                }
            }
        }
        println("[HUB-GUARD] screen changed: $screen, lastHubFacilityId=${qState.lastHubFacilityId}")
        val isOnPlanet = screen is Screen.Planet ||
            screen is Screen.Facility ||
            screen is Screen.Dialogue ||
            screen is Screen.TasksList
        if (isOnPlanet && navState.landingActive) {
            navState.landingActive = false
            navState.landingProgress = 0f
        }
        // TD-21.6-e: ѝброѝ hub-guard при выходе из Facility.
        // Facility → Dialogue → Facility: не ѝбраѝываем (защита от зацикливаниѝ).
        // Facility → Planet/TasksList/System/... → Facility: ѝброѝ, hub откроетѝѝ ѝнова.
        when (screen) {
            is Screen.Facility, is Screen.Dialogue -> { /* keep */ }
            else -> qState.resetHubGuard()
        }
    }

    // c.9.7: music switching — MP3, WAV, OGG и FLAC через OpenAL backend.
    // TD-63 шаг 5: в бою музыка определѝетѝѝ combatState, не ѝтарым ѝнапшотом фазы.
    val inCombatNow = (screen as? Screen.System)
        ?.let { root.session.sessionLoader(it.systemId) }
        ?.combatState
        ?.isResolving == true ||
        (screen as? Screen.System)
            ?.let { root.session.sessionLoader(it.systemId) }
            ?.let { it.inCombat } == true
    LaunchedEffect(screen, inCombatNow, navState.currentPlanetId) {
        val inCombat = inCombatNow
        val root = System.getProperty("oncraft.assets.dir") ?: "content/assets"

        val onPlanetOrFacility = screen is Screen.Planet ||
            screen is Screen.Facility ||
            screen is Screen.Dialogue ||
            screen is Screen.TasksList

        val planetId = navState.currentPlanetId
        val parentId = navState.currentParentPlanetId
        val rootFile = java.io.File(root)
        val ownAmbient = if (planetId != null) "audio/planets/${planetId}_ambient.mp3" else null
        val parentAmbient = if (parentId != null) "audio/planets/${parentId}_ambient.mp3" else null
        val ambientId = when {
            ownAmbient != null && java.io.File(rootFile, ownAmbient).exists() -> ownAmbient
            parentAmbient != null && java.io.File(rootFile, parentAmbient).exists() -> parentAmbient
            else -> ownAmbient  // пуѝть exists-проверка ниже отфильтрует
        }

        val wantId = when {
            inCombat -> "audio/music/combat.mp3"
            onPlanetOrFacility && ambientId != null -> ambientId
            else -> "audio/music/galaxy.mp3"
        }
        // Молча пропуѝкаем, еѝли файла нет — не ѝпамим в stderr.
        if (java.io.File(root, wantId).exists()) {
            org.oncraft.audio.AudioEngine.playMusic(wantId)
        }
    }

    // c.2.9: take-off animation loop — незавиѝимо от screen.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(33L)
            if (navState.takeoffActive) {
                navState.takeoffProgress = (navState.takeoffProgress + 0.05f).coerceAtMost(1f)
                if (navState.takeoffProgress >= 1f) {
                    navState.takeoffActive = false
                    navState.takeoffProgress = 1f   // оѝтавить 1, пока ѝледующий кадр не покажет ship в полный размер
                }
            }
        }
    }

    /**
     * TD-65 §5: обработка клавиш центрированиѝ камеры.
     * "Враг" = любой корабль в ѝиѝтеме кроме игрока.
     */
    LaunchedEffect(Unit) {
        cameraKeySignal.collect { mode ->
            if (mode.isEmpty()) return@collect
            val sysScreen = screen as? Screen.System ?: return@collect
            val session = root.session.sessionLoader(sysScreen.systemId)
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
                    // F: центрировать на выбранном объекте, еѝли он еѝть.
                    // Сейчаѝ "выбран" = цель боѝ (worldState.combatTarget); иначе no-op.
                    val targetId = worldState.combatTarget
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
            val sys = root.session.sessionLoader(sysScreen.systemId)
                ?: return@collect
            // TD-63/КР2: Space = прервать ход / запуѝтить ход. Единый цикл — и в бою, и вне боѝ.
            // RESOLVING — прервать и гаѝим Auto. PLANNING — запуѝтить ход (Auto не мешает).
            when (sys.worldPhase) {
                org.oncraft.session.api.WorldPhase.RESOLVING -> {
                    worldState.autoContinue = false
                    sys.requestPauseAfterTurn()
                    appState.refreshPlayer()
                }
                org.oncraft.session.api.WorldPhase.PLANNING -> {
                    org.oncraft.ui.desktop.combat.resumeAfterTurnStart(
                        sys.startTurn() is Result.Success,
                    ) { paused = false }
                    appState.refreshPlayer()
                }
            }
            return@collect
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
    //
    // Задача 0.3 (§5.12): сам цикл вынесен в `:slices-session` — `GameLoop`.
    // Здесь остался только UI-слой: обновление `worldState`, звуки,
    // авто-лендинг и пауза по прибытии. Причина выноса: пока тики считались
    // в Compose-корутине, цикл нельзя было запустить без Compose.
    LaunchedEffect(screen, pausePolicy) {
        val sysScreen = screen as? Screen.System ?: return@LaunchedEffect
        if (pausePolicy == PausePolicy.NEVER) return@LaunchedEffect

        var hadTarget = false
        val landingCoordinator = org.oncraft.ui.desktop.world.LandingCoordinator(navState)
        val gameLoop = UiGameLoop(
            tickSource = {
                root.session.sessionLoader(sysScreen.systemId)
            },
            isPaused = { currentPaused },
            timeScale = { currentTimeScale.value },
            beforeTick = { session ->
                renderState.capturePrev(session)
                hadTarget = session.playerShip()?.targetCoordinates != null
            },
            afterTick = { session ->
                appState.hudTimeTick = session.gameTime.tick
                val hasTarget = session.playerShip()?.targetCoordinates != null
                if (hadTarget && !hasTarget && session.combatState == null) {
                    // KR2-style: arrival pauses the game for next order.
                    paused = true
                }
                // TD-20.7a: мир тикает и вне активной системы.
                root.session.aggregateTicker.tick(session.gameTime.tick)
                // Репутация затухает по игровым часам, не по wall clock.
                root.session.tickReputationDecay(session.gameTime.totalHours.toLong())
                val sysSnap = session
                val wp = if (sysSnap.combatState == null) {
                    // c.2.7 fix: небоевой режим — тоже показываем флажок по target корабля.
                    sysSnap.playerShip()?.targetCoordinates
                } else {
                    val planWp = sysSnap.combatState?.plans?.get(sysSnap.playerShipId)?.firstWaypoint
                    planWp ?: sysSnap.playerShip()?.targetCoordinates
                }
                if (wp != worldState.combatWaypoint) {
                    worldState.combatWaypoint = wp
                }
                val tgt = sysSnap.combatState?.plans?.get(sysSnap.playerShipId)?.target
                if (tgt != worldState.combatTarget) {
                    worldState.combatTarget = tgt
                }
                val shots = sysSnap.combatState?.lastShots ?: emptyList()
                if (shots != worldState.combatShots) {
                    worldState.combatShots = shots
                    val targetId = sysSnap.combatState?.plans?.get(sysSnap.playerShipId)?.target
                    val newDmg = if (targetId != null) {
                        shots.filter { it.targetId == targetId }.sumOf { it.damage }
                    } else 0
                    if (newDmg > 0) {
                        worldState.combatLastDamage = newDmg
                        val targetShip = targetId?.let { sysSnap.state.findShip(it) }
                        val prevHp = worldState.combatTargetHp
                        val hullLost = targetShip != null && prevHp != null &&
                            targetShip.ship.hullHp < prevHp.first
                        worldState.damagePopupIsShield = !hullLost
                        worldState.damageEventCounter++
                    } else {
                        worldState.combatLastDamage = 0
                    }

                    // c.3.4 / TD-109c fix: звук выстрела — по одному в свой момент.
                    val elapsedTicks = worldState.volleyElapsedTicks
                    if (elapsedTicks < Float.MAX_VALUE) {
                        val playerVolley = shots.filter { it.shooterId == sysSnap.playerShipId }
                        playerVolley.forEach { shot ->
                            val key = shot.volleyIndex
                            if (key in worldState.playedVolleyIndices) return@forEach
                            if (elapsedTicks >= shot.delayTicks) {
                                AudioEngine.play("audio/combat/laser.wav")
                                worldState.playedVolleyIndices =
                                    worldState.playedVolleyIndices + key
                            }
                        }
                    }
                    worldState.combatShotsPlayedCount = shots.count { it.shooterId == sysSnap.playerShipId }

                    // c.3.4: звук попадания/взрыва по цели.
                    if (targetId != null) {
                        val targetShip = sysSnap.state.findShip(targetId)
                        if (targetShip != null) {
                            val currentHp = targetShip.ship.hullHp to targetShip.ship.shieldHp
                            val prevHp = worldState.combatTargetHp
                            if (prevHp != null && prevHp != currentHp) {
                                val hpLost = (prevHp.first - currentHp.first) + (prevHp.second - currentHp.second)
                                if (hpLost > 0) {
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
                            worldState.combatTargetHp = currentHp
                        } else {
                            worldState.combatTargetHp = null
                        }
                    } else {
                        worldState.combatTargetHp = null
                    }

                    // Если игрок больше не стрелял в этом ходу — обнулим счётчик для следующего RESOLVING.
                    if (sysSnap.combatState?.isResolving != true) {
                        worldState.combatShotsPlayedCount = 0
                        worldState.playedVolleyIndices = emptySet()
                    }
                }
                // c.2.5: Space-abort — если игрок нажал Space в RESOLVING, прерываем после такта.
                org.oncraft.ui.desktop.combat.CombatHandlers.abortCombatIfRequested(
                    worldState = worldState,
                    session = sysSnap,
                    onCancelled = { navState.cancelLanding() },
                )

                // TD-63 §8: auto-continue.
                org.oncraft.ui.desktop.combat.CombatHandlers
                    .autoContinueTurn(worldState, sysSnap) { paused = false }

                landingCoordinator.onTick(session)
            },
            stopBatch = { landingCoordinator.stopBatch },
        )

        while (true) {
            kotlinx.coroutines.delay(TickConfig.LOGIC_INTERVAL_MS)
            landingCoordinator.beginBatch()
            root.session.sessionLoader(sysScreen.systemId)?.let(landingCoordinator::onTick)
            val ran = gameLoop.runOnce() > 0
            landingCoordinator.consumeCompletion()?.let { (session, pending) ->
                completeLandingTransition(
                    transitions = root.session.locationTransitions,
                    targetId = pending,
                    navState = navState,
                    onSuccess = {
                        worldState.clearCombat()
                        appState.hudTimeTick = session.gameTime.tick
                        appState.refreshPlayer()
                        navigateTo(Screen.Planet(pending))
                    },
                    onFailure = { message -> System.err.println("[AutoLand] failed: $message") },
                )
            }
            // markTick — только когда тики реально были.
            //
            // `markTick` сбрасывает alpha интерполяции в 0. На паузе
            // (`PLANNING`, окно, автопилот ждёт приказа) `runOnce` возвращает 0,
            // и если дёргать отметку всё равно — alpha обнуляется каждые 33 мс,
            // и корабли «дёргаются» вместо заморозки. До выноса цикла отметка
            // стояла под `if (didTick)`; это поведение восстановлено.
            if (ran) renderState.markTick(System.nanoTime())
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

    // Legacy missions removed — using Activity system instead
    val activeMissions = emptyList<String>()

    // TD-21.1: tracked Activities длѝ HUD.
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

    // Legacy missions removed — no markers
    val missionMarkers = emptyMap<String, Int>()

    Column(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                drawContent()
                // c.9.3: чёрный overlay поверх вѝего контента.
                val a = screenFade.value
                if (a > 0.005f) {
                    drawRect(Color.Black.copy(alpha = a))
                }
            }
    ) {
        // c.9.7: HUD не показываем в главном меню.
        // `ship` больше не `!!`: `resolvePlayerShip` возвращает null, если
        // игрок уже не в системе (перешёл на планету, а сессия выгружена).
        // Раньше это был потенциальный NPE прямо в Compose.
        if (screen !is Screen.MainMenu) player?.let { p ->
            resolvePlayerShip(screen, root)?.let { ship ->
            PlayerHud(
                playerState = p,
                ship = ship,
                currentLanguage = currentLanguage,
                onLanguageChange = { newLang ->
                    currentLanguage = newLang
                },
                breadcrumb = breadcrumb,
                activeMissions = activeMissions,
                trackedActivities = trackedActivities,
                onMissionsClick = if (screen !is Screen.TasksList) {
                    { navigateTo(Screen.TasksList(null)) }
                } else null,
                onShipClick = { navigateTo(Screen.Ship(returnTo = screen)) },
                messages = messages,
                worldPhase = (screen as? Screen.System)
                    ?.let { root.session.sessionLoader(it.systemId) }
                    ?.worldPhase,
                onTurnClick = {
                    // Кнопка хода: RESOLVING — прервать, PLANNING — запустить.
                    org.oncraft.ui.desktop.combat.CombatHandlers.onTurnClick(
                        root = root,
                        appState = appState,
                        worldState = worldState,
                        screen = screen,
                        onResume = { paused = false },
                    )
                },
                autoContinue = worldState.autoContinue,
                onToggleAutoContinue = { worldState.autoContinue = !worldState.autoContinue },
                onSettingsClick = { appState.showSettings = true },
                // TD-65 §8: кнопки центрированиѝ камеры.
                onCenterClick = { cameraState.centerOnPlayer() },
                onCenterNearestEnemy = {
                    org.oncraft.ui.desktop.combat.CombatHandlers
                        .findEnemy(root, screen, farthest = false)
                        ?.let { cameraState.centerOn(it.positionFloat.first, it.positionFloat.second) }
                },
                onCenterFarthestEnemy = {
                    org.oncraft.ui.desktop.combat.CombatHandlers
                        .findEnemy(root, screen, farthest = true)
                        ?.let { cameraState.centerOn(it.positionFloat.first, it.positionFloat.second) }
                },
                hasEnemies = run {
                    val sysScreen = screen as? Screen.System
                    val sys = sysScreen?.let { root.session.sessionLoader(it.systemId) }
                    sys != null && sys.state.ships.keys.any { it != sys.playerShipId }
                },
                gameTime = gameTimeStr
            )
            }
        }   // c.9.7: закрывает if (screen !is Screen.MainMenu)
        // c.8.2: диалог наѝтроек — п��верх вѝего.
        if (appState.showSettings) {
            SettingsDialog(
                settings = appState.appSettings,
                currentLanguage = currentLanguage,
                messages = messages,
                onSettingsChange = { newSettings ->
                    appState.appSettings = newSettings
                    settingsStore.save(newSettings)
                    currentLanguage = newSettings.language
                },
                onClose = { appState.showSettings = false }
            )
        }
        if (screen is Screen.MainMenu) {
            MainMenu(
                messages = messages,
                hasSave = hasSave,
                onPlay = { navigateTo(Screen.Galaxy) },
                onContinue = { navigateTo(Screen.Galaxy) },
                onSettings = { appState.showSettings = true },
                onExit = { kotlin.system.exitProcess(0) },
                onSave = { onSave("slot1") },
                onLoad = { onLoad("slot1") }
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
                    // Запуѝтить galaxyEngine ОДИН раз при загрузке галактики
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
                            // Экран системы вынесен в system/SystemScreenHost.kt.
                            org.oncraft.ui.desktop.system.SystemScreenHost(
                                root = root,
                                appState = appState,
                                scope = scope,
                                screen = screen,
                                systemId = s.systemId,
                                galaxyState = galaxyState,
                                messages = messages,
                                navState = navState,
                                qState = qState,
                                worldState = worldState,
                                cameraState = cameraState,
                                renderState = renderState,
                                navigateTo = navigateTo,
                                onPaused = { paused = it },
                            )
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
                                                takeoffTransition(
                                                    transitions = root.session.locationTransitions,
                                                    navState = navState,
                                                    onSuccess = { state ->
                                                        appState.refreshPlayer()
                                                        val sysId = state.currentSystemId
                                                        if (sysId.isNotBlank()) {
                                                            root.session.sessionLoader(sysId)?.let { sysS ->
                                                                appState.hudTimeTick = sysS.gameTime.tick
                                                                paused = true
                                                            }
                                                            navState.takeoffProgress = 0f
                                                            navState.takeoffActive = true
                                                            navigateTo(Screen.System(sysId))
                                                        } else {
                                                            System.err.println("[TakeOff] currentSystemId is blank, fallback to Galaxy")
                                                            navigateTo(Screen.Galaxy)
                                                        }
                                                    },
                                                    onFailure = { message ->
                                                        System.err.println("[TakeOff] failed: $message")
                                                    },
                                                )
                                            }
                                        },
                                        onFacilityClick = { facilityId ->
                                            scope.launch {
                                                enterFacilityTransition(
                                                    transitions = root.session.locationTransitions,
                                                    facilityId = facilityId,
                                                    navState = navState,
                                                    onSuccess = { facility ->
                                                        if (facility.type == org.oncraft.space.model.FacilityType.MARKET) {
                                                            navigateTo(
                                                                Screen.Market(
                                                                    facilityId,
                                                                    returnTo = Screen.Planet(navState.currentPlanetId ?: ""),
                                                                ),
                                                            )
                                                        } else {
                                                            navigateTo(Screen.Facility(facilityId))
                                                        }
                                                    },
                                                    onFailure = { message ->
                                                        System.err.println("[Facility] enter failed: $message")
                                                    },
                                                )
                                            }
                                        },
                                        messages = messages,
                                        // Решение 2026-10-21: склад доступен на планете/луне —
                                        // у каждой локации свой бесконечный инвентарь.
                                        onStorage = {
                                            navigateTo(
                                                Screen.Storage(
                                                    locationId = ps.planet.id,
                                                    locationName = ps.planet.name,
                                                    returnTo = s,
                                                )
                                            )
                                        },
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
                                            //
                                            // Для рынка авто-диалог отключён: игрок идёт торговать,
                                            // а не слушать NPC. Владелец: «когда я сразу нажимаю
                                            // маркет, хочется увидеть сразу рынок».
                                            val autoOpenAllowed = facility.type != FacilityType.MARKET
                                            if (autoOpenAllowed && hubDialogueId != null &&
                                                qState.lastHubFacilityId != s.facilityId
                                            ) {
                                                qState.lastHubFacilityId = s.facilityId
navState.currentFacilityId = s.facilityId
                                                qState.activeDialogueOverlay = hubDialogueId to (hubNpcId ?: "dispatcher")
                                            }
                                        }
                                        // Legacy missions removed — no readyToTurnIn/objectiveHere
                                        val readyToTurnIn = emptyList<Any>()
                                        val objectiveHere = emptyList<Any>()

                                        // Legacy missions removed — using Activity system instead
                                        val storyMissions = emptyList<Any>()

                                        // Legacy quests removed — use Activity system instead
                                        val availableQuests = emptyList<Any>()

                                        Box(modifier = Modifier.fillMaxSize()) {
                                        FacilityScreen(
                                            facility = facility,
                                            body = pr,
                                            readyToTurnIn = readyToTurnIn,
                                            objectiveHere = objectiveHere,
                                            totalTasksCount = storyMissions.size + availableQuests.size,
                                            onTalk = {
navState.currentFacilityId = s.facilityId
                                                // TD-21.6-f: hub-диалог — через overlay (как auto-open).
                                                val hubDialogueId = facility.hubDialogueId
                                                val hubNpcId = facility.hubNpcId
                                                if (hubDialogueId != null) {
                                                    qState.openOverlay(hubDialogueId, hubNpcId ?: "dispatcher")
                                                } else if (s.facilityId.contains("bar", ignoreCase = true)) {
                                                    // TD-21: BAR → barkeeper (через Screen.Dialogue, оѝтаётѝѝ fallback).
                                                    navigateTo(Screen.Dialogue("barkeeper_greeting", "barkeeper"))
                                                }
                                            },
                                            onTasks = {
navState.currentFacilityId = s.facilityId
                                                navigateTo(Screen.TasksList(s.facilityId))
                                            },
                                            onMarket = if (facility.type == FacilityType.MARKET) {
                                                { navigateTo(Screen.Market(facility.id, returnTo = s)) }
                                            } else null,
                                            // TD-79b: NPC в ангаре ѝтого объекта (pr.id = planet/moon/station id).
                                            hangarShips = root.session.instanceRegistry.all()
                                                .filter { inst ->
                                                    val loc = inst.location
                                                    loc is org.oncraft.world.model.InstanceLocation.InHangar &&
                                                        loc.hangar.objectId == pr.id
                                                }
                                                .map { inst -> inst.instanceId },
                                             onTurnIn = { missionId ->
                                                 // Legacy missions removed — no-op
                                                 System.err.println("[Mission] turn-in removed — use Activity system instead")
                                             },
                                            onBack = {
                                                scope.launch {
                                                    leaveFacilityTransition(
                                                        transitions = root.session.locationTransitions,
                                                        navState = navState,
                                                        onSuccess = {
                                                            if (planetId != null) navigateTo(Screen.Planet(planetId))
                                                            else navigateTo(Screen.Galaxy)
                                                        },
                                                        onFailure = { message ->
                                                            System.err.println("[Facility] leave failed: $message")
                                                        },
                                                    )
                                                }
                                            },
                                            messages = messages
                                        )

                                        // TD-21.6-f: inline hub-диалог поверх Facility.
                                        qState.activeDialogueOverlay?.let { (dlgId, npc) ->
                                            DialogueHost(
                                                dialogueId = dlgId,
                                                npcId = npc,
                                                root = root,
                                                messages = messages,
                                                player = player,
                                                sessionId = qState.dialogueSessionId,
                                                tick = qState.dialogueTick,
                                                scope = scope,
                                                onSessionCreated = { qState.dialogueSessionId = it },
                                                onSessionCleared = {
                                                    qState.closeDialogue()
                                                },
                                                onTickAdvance = { qState.dialogueTick++ },
                                                onPlayerRefresh = { appState.refreshPlayer() },
                                                onBack = {
                                                    // Закрытие оверлеѝ — проѝто ѝнимаем, без navigateTo.
                                                    qState.activeDialogueOverlay = null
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
                                sessionId = qState.dialogueSessionId,
                                tick = qState.dialogueTick,
                                scope = scope,
                                onSessionCreated = { qState.dialogueSessionId = it },
                                onSessionCleared = { qState.dialogueSessionId = null },
                                onTickAdvance = { qState.dialogueTick++ },
                                onPlayerRefresh = { appState.refreshPlayer() },
                                onBack = {
                                    val fid = navState.currentFacilityId ?: ""
                                    if (fid.isNotBlank()) {
                                        navigateTo(Screen.Facility(fid))
                                    } else {
                                        navigateTo(Screen.Planet(navState.currentPlanetId ?: ""))
                                    }
                                },
                            )
                        }
                        is Screen.TasksList -> {
                            // Список задач вынесен в tasks/TasksListHost.kt.
                            org.oncraft.ui.desktop.tasks.TasksListHost(
                                root = root,
                                appState = appState,
                                scope = scope,
                                screen = screen,
                                facilityId = s.facilityId,
                                qState = qState,
                                navigateTo = navigateTo,
                            )
                        }
                        is Screen.Market -> {
                            // Экран рынка вынесен в market/MarketHost.kt.
                            org.oncraft.ui.desktop.market.MarketHost(
                                root = root,
                                scope = scope,
                                messages = messages,
                                player = player,
                                returnTo = s.returnTo,
                                marketId = s.facilityId,
                                navState = navState,
                                navigateTo = navigateTo,
                            )
                        }
                        is Screen.ActivityDetail -> {
                            // Экран активности вынесен в activity/ActivityDetailHost.kt.
                            org.oncraft.ui.desktop.activity.ActivityDetailHost(
                                root = root,
                                appState = appState,
                                scope = scope,
                                navState = navState,
                                messages = messages,
                                player = player,
                                activityId = s.activityId,
                                facilityId = s.facilityId,
                                navigateTo = navigateTo,
                                returnTo = s.returnTo,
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
                                // Где мы находимся: от этого зависит только смена корпуса.
                                // Обработчики лоадаута живут в ShipLoadoutHandlers.
                                val shipReturnTo = (screen as? Screen.Ship)?.returnTo
                                // Луны берём из модели загруженной системы. Префикс id не
                                // годится: в контенте они luna, phobos, io, tc2_moon_a.
                                fun systemIdOf(s: Screen?): String? = when (s) {
                                    is Screen.System -> s.systemId
                                    is Screen.Ship -> systemIdOf(s.returnTo)
                                    is Screen.Market -> systemIdOf(s.returnTo)
                                    is Screen.ActivityDetail -> systemIdOf(s.returnTo)
                                    else -> null
                                }
                                val lunaIds: Set<String> = systemIdOf(screen)
                                    ?.let { root.session.sessionLoader(it) }
                                    ?.map
                                    ?.planets
                                    ?.flatMap { p -> p.moons.map { it.id } }
                                    ?.toSet()
                                    .orEmpty()
                                val dock = org.oncraft.ui.desktop.loadout.ShipLoadoutHandlers
                                    .dockingFor(shipReturnTo) { id -> id in lunaIds }
                                val loadoutBlock = org.oncraft.app.ship.LoadoutRules.editBlockReason(dock, ship)
                                org.oncraft.ui.desktop.loadout.ShipLoadoutHandlers.SyncSlotsOnEnter(
                                    root = root,
                                    appState = appState,
                                    shipId = ship.id,
                                    hullId = ship.hullId,
                                )
                                val handlers = org.oncraft.ui.desktop.loadout.ShipLoadoutHandlers
                                ShipScreen(
                                    ship = ship,
                                    modules = modules,
                                    inventory = player?.inventory ?: org.oncraft.inventory.model.Inventory.EMPTY,
                                    onInstall = { slotIndex, instanceId ->
                                        handlers.install(root, appState, scope, dock, slotIndex, instanceId)
                                    },
                                    onUninstall = { slotIndex ->
                                        handlers.uninstall(root, appState, scope, dock, slotIndex)
                                    },
                                    onSwap = { slotIndex, newInstanceId ->
                                        handlers.swap(root, appState, scope, dock, slotIndex, newInstanceId)
                                    },
                                    onMoveModule = { fromIndex, toIndex ->
                                        handlers.moveModule(root, appState, scope, dock, fromIndex, toIndex)
                                    },
                                    onUnlock = { slotIndex ->
                                        handlers.unlockSlot(
                                            root = root,
                                            appState = appState,
                                            scope = scope,
                                            dock = dock,
                                            slotIndex = slotIndex,
                                            onPaidNotEnough = { cost ->
                                                appState.unlockError = "Мало кредитов: нужно $cost"
                                            },
                                        )
                                    },
                                    unlockError = appState.unlockError ?: loadoutBlock,
                                    canChangeHull = org.oncraft.app.ship.LoadoutRules.canChangeHull(dock),
                                    onSetAllocation = { slotIndex, allocation ->
                                        handlers.setAllocation(root, appState, scope, dock, slotIndex, allocation)
                                    },
                                    onToggleModule = { slotIndex, enabled ->
                                        handlers.setEnabled(root, appState, scope, dock, slotIndex, enabled)
                                    },
                                    energyDemand = org.oncraft.app.ship.LoadoutRules.demandOfTenths(
                                        ship.slots,
                                    ) { moduleId -> modules[moduleId]?.energyCost ?: 0 },
                                    energyCapacity = ship.slots
                                        .sumOf { slot ->
                                            slot.moduleId
                                                ?.let { modules[it]?.stats?.get("energyCapacity") }
                                                ?: 0
                                        } * org.oncraft.entity.model.Slot.ENERGY_SCALE,
                                    instanceDurability = { instanceId ->
                                        player?.inventory?.find(instanceId)?.durability
                                    },
                                    onRemoveHull = {
                                        handlers.removeHull(root, appState, scope, dock)
                                    },
                                    // TD-211: обратной операции не было — корпус
                                    // снимался, а надеть новый было нечем.
                                    onInstallHull = { instanceId ->
                                        handlers.installHull(root, appState, scope, dock, instanceId)
                                    },
                                    onBack = { navigateTo(s.returnTo) },
                                )
                            }
                        }
                        is Screen.Storage -> {
                            // Экран склада вынесен в storage/StorageHost.kt.
                            org.oncraft.ui.desktop.storage.StorageHost(
                                root = root,
                                scope = scope,
                                player = player,
                                locationId = s.locationId,
                                locationName = s.locationName,
                                returnTo = s.returnTo,
                                navigateTo = navigateTo,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * TD-20.11: ������ �������� ��������� ������� ������.
 * � System � �� state.ships (������ HP �����������).
 * ��� System � �� playerShipRef (���������).
 */
private fun resolvePlayerShip(
    screen: Screen,
    root: org.oncraft.app.slices.root.RootSlices
): org.oncraft.ship.model.ShipInstance? {
    return when (screen) {
        is Screen.System -> {
            val sys = root.session.sessionLoader(screen.systemId)
            val shipId = sys?.playerShipId
            shipId?.let { sys?.state?.ships?.get(it)?.ship }
        }
        is Screen.Galaxy,
        is Screen.Planet,
        is Screen.Facility,
        is Screen.Dialogue,
        is Screen.TasksList,
        is Screen.ActivityDetail,
        is Screen.Ship,
        is Screen.Market,
        is Screen.Storage,
        is Screen.MainMenu -> {
            root.session.playerShipRef
        }
    }
}

/**
 * ActivityRow: отображает одну активность в списке задач.
 */
@Composable
internal fun ActivityRow(
    meta: org.oncraft.activity.model.ActivityMeta,
    onActivityClick: () -> Unit,
    onTrack: (() -> Unit)?,
    onReplay: (() -> Unit)? = null,
    isCompleted: Boolean = false
) {
    val isReadyToTurnIn = meta.active?.readyToTurnIn == true
    val prefix = when {
        isReadyToTurnIn -> "★"
        meta.active?.tracked == true -> "◉"
        isCompleted -> "✓"
        else -> "○"
    }
    val subtitle = when {
        isReadyToTurnIn -> "Готово к сдаче"
        isCompleted -> "Завершено"
        else -> "${meta.completedSteps}/${meta.totalSteps} steps"
    }
    // TD-138: для завершённого квеста клик по строке бессмысленен —
    // ActiveActivity нет, ActivityDetail покажет только «Принять», которое
    // отобьётся isCompleted. Единственное действие — явная кнопка «Переиграть».
    if (!isCompleted) {
        SoundButton(
            onClick = onActivityClick,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = "$prefix ${meta.title}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(text = subtitle, color = Color(0xFFB0C4DE), fontSize = 11.sp)
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(text = "$prefix ${meta.title}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(text = subtitle, color = Color(0xFF90A4AE), fontSize = 11.sp)
        }
    }
    if (onTrack != null) {
        SoundButton(
            onClick = onTrack,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
        ) {
            Text(
                text = if (meta.active?.tracked == true) "Untrack" else "Track",
                fontSize = 10.sp,
                color = Color(0xFF90A4AE)
            )
        }
    }
    if (onReplay != null) {
        SoundButton(
            onClick = onReplay,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
        ) {
            Text(
                text = "⟳ Переиграть",
                fontSize = 10.sp,
                color = Color(0xFFFFD54F) // Yellow
            )
        }
    }
}
