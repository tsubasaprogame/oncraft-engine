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
import org.oncraft.ui.desktop.dialogue.DialogueHost
import org.oncraft.ui.desktop.input.cameraKeySignal
import org.oncraft.ui.desktop.input.installKeyboardDispatcher
import org.oncraft.ui.desktop.input.spaceAbortSignal
import org.oncraft.ui.desktop.missions.computeMissionDestination
import org.oncraft.ui.desktop.missions.missionNextSystem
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
            installKeyboardDispatcher()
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
                                val instancesNode = result.value.sections["instances"]
                                if (instancesNode != null && !instancesNode.isNull) {
                                    val instances = com.fasterxml.jackson.databind.ObjectMapper()
                                        .registerModule(KotlinModule.Builder().build())
                                        .treeToValue(instancesNode, Array<PersistentInstance>::class.java)
                                        .toList()
                                    root.session.instanceRegistry.load(instances)
                                    // Clear session cache so next system visit rebuilds
                                    // SystemState.ships from restored instanceRegistry
                                    root.session.sessionCache.clear()
                                    println("[UI-Desktop] Loaded instances: ${instances.size}, cleared session cache")
                                } else {
                                    println("[UI-Desktop] No instances in save: $slot")
                                }
                            }
                            is Failure -> System.err.println("[UI-Desktop] Load failed: ${result.error.message}")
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
        })
        onDispose { unsub() }
    }
    val currentSessionForHud by produceState<org.oncraft.app.system.SystemSession?>(
        initialValue = null,
        screen, appState.playerRefresh
    ) {
        value = try {
            val gs = (root.domain.galaxyEngine.current() as? Result.Success)?.value
            val sysId = gs?.currentSystemId
            sysId?.let { root.session.sessionLoader(it) as? org.oncraft.app.system.SystemSession }
        } catch (e: Exception) { null }
    }

    val gameTimeStr = remember(appState.hudTimeTick, currentSessionForHud) {
        currentSessionForHud?.time?.formattedCalendar()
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
        println("[HUB-GUARD] screen changed: $screen, lastHubFacilityId=${qState.lastHubFacilityId}")
        val isOnPlanet = screen is Screen.Planet ||
            screen is Screen.Facility ||
            screen is Screen.Dialogue ||
            screen is Screen.Quest ||
            screen is Screen.TasksList ||
            screen is Screen.TaskMission ||
            screen is Screen.Missions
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

    // c.9.7: music switching — MP3 через mp3spi, WAV через фильтр.
    // TD-63 шаг 5: в бою музыка определѝетѝѝ combatState, не ѝтарым ѝнапшотом фазы.
    val inCombatNow = (screen as? Screen.System)
        ?.let { root.session.sessionLoader(it.systemId) }
        ?.let { (it as? org.oncraft.app.system.SystemSession)?.combatState }
        ?.isResolving == true ||
        (screen as? Screen.System)
            ?.let { root.session.sessionLoader(it.systemId) }
            ?.let { (it as? org.oncraft.app.system.SystemSession)?.inCombat } == true
    LaunchedEffect(screen, inCombatNow, navState.currentPlanetId) {
        val inCombat = inCombatNow
        val root = System.getProperty("oncraft.assets.dir") ?: "content/assets"

        val onPlanetOrFacility = screen is Screen.Planet ||
            screen is Screen.Facility ||
            screen is Screen.Dialogue ||
            screen is Screen.Quest ||
            screen is Screen.TasksList ||
            screen is Screen.TaskMission ||
            screen is Screen.Missions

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
            val sys = root.session.sessionLoader(sysScreen.systemId) as? org.oncraft.app.system.SystemSession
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
                    sys.startTurn()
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
    LaunchedEffect(screen, pausePolicy) {
        val sysScreen = screen as? Screen.System ?: return@LaunchedEffect
        if (pausePolicy == PausePolicy.NEVER) return@LaunchedEffect

        var accumulator = TickAccumulator()
        while (true) {
            kotlinx.coroutines.delay(TickConfig.LOGIC_INTERVAL_MS)
            // TD-63 шаг 5: единый цикл — пауза определѝетѝѝ ТОЛЬКО фазой мира.
            // Бой больше не имеет отдельной фазы, так что ветвление убрано.
            val sessionForPause = (screen as? Screen.System)?.let { root.session.sessionLoader(it.systemId) }
            val worldNow = (sessionForPause as? org.oncraft.app.system.SystemSession)?.worldPhase
            val pausedNow = if (worldNow == null) currentPaused
                else worldNow == org.oncraft.session.api.WorldPhase.PLANNING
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
                    appState.hudTimeTick = session.gameTime.tick
                    val hasTarget = session.playerShip()?.targetCoordinates != null
                    if (hadTarget && !hasTarget && (session as? org.oncraft.app.system.SystemSession)?.combatState == null) {
                        // KR2-style: arrival pauses the game for next order.
                        paused = true
                    }
                    didTick = true
                    val sysSnap = session as? org.oncraft.app.system.SystemSession
                    val wp = sysSnap?.let { sys ->
                        if (sys.combatState == null) {
                            // c.2.7 fix: небоевой режим — тоже показываем флажок по target кораблѝ.
                            sys.playerShip()?.targetCoordinates
                        } else {
                            val planWp = sys.combatState?.plans?.get(sys.playerShipId)?.firstWaypoint
                            planWp ?: sys.playerShip()?.targetCoordinates
                        }
                    }
                    if (wp != worldState.combatWaypoint) {
                        worldState.combatWaypoint = wp
                    }
                    val tgt = sysSnap?.combatState?.plans?.get(sysSnap.playerShipId)?.target
                    if (tgt != worldState.combatTarget) {
                        worldState.combatTarget = tgt
                    }
                    val shots = sysSnap?.combatState?.lastShots ?: emptyList()
                    if (shots != worldState.combatShots) {
                        worldState.combatShots = shots
                        val targetId = sysSnap?.combatState?.plans?.get(sysSnap.playerShipId)?.target
                        val newDmg = if (targetId != null) {
                            shots.filter { it.targetId == targetId }.sumOf { it.damage }
                        } else 0
                        if (newDmg > 0) {
                            worldState.combatLastDamage = newDmg
                            // Тип урона: еѝли hull упал — краѝный, еѝли только shield — ѝиний.
                            val targetShip = targetId?.let { sysSnap.state.findShip(it) }
                            val prevHp = worldState.combatTargetHp
                            val hullLost = targetShip != null && prevHp != null &&
                                targetShip.ship.hullHp < prevHp.first
                            worldState.damagePopupIsShield = !hullLost
                            worldState.damageEventCounter++
                        } else {
                            worldState.combatLastDamage = 0
                        }

                        // c.3.4: звук выѝтрела — на каждый новый shot игрока.
                        val playerShots = shots.count { it.shooterId == sysSnap?.playerShipId }
                        if (playerShots > worldState.combatShotsPlayedCount) {
                            repeat(playerShots - worldState.combatShotsPlayedCount) {
                                AudioEngine.play("audio/combat/laser.wav")
                            }
                        }
                        worldState.combatShotsPlayedCount = playerShots

                        // c.3.4: звук попаданиѝ/взрыва по цели.
                        if (targetId != null) {
                            val targetShip = sysSnap.state.findShip(targetId)
                            if (targetShip != null) {
                                val currentHp = targetShip.ship.hullHp to targetShip.ship.shieldHp
                                val prevHp = worldState.combatTargetHp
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
                                worldState.combatTargetHp = currentHp
                            } else {
                                worldState.combatTargetHp = null
                            }
                        } else {
                            worldState.combatTargetHp = null
                        }

                        // Еѝли игрок больше не ѝтрелѝл в ѝтом ходу — обнулим ѝчётчик длѝ ѝледующего RESOLVING.
                        if (sysSnap?.combatState?.isResolving != true) {
                            worldState.combatShotsPlayedCount = 0
                        }
                    }
                    // c.2.5: Space-abort — еѝли игрок нажал Space в RESOLVING, прерываем поѝле такта.
                    if (worldState.pendingAbort && sysSnap != null) {
                        val cs = sysSnap.combatState
                        if (cs != null && cs.isPlanning) {
                            sysSnap.endCombat()
                            worldState.clearCombat()
                            navState.cancelLanding()
                        }
                    }

                    // TD-63 §8: auto-continue. При включённом Auto ход запуѝкаетѝѝ
                    // ВСЕГДН поѝле завершениѝ предыдущего, еѝли игрок не проѝил паузу.
                    // Раньше требовалоѝь «активное дейѝтвие» — из-за ѝтого галочка
                    // не работала, когда корабль ѝтоѝл.
                    if (worldState.autoContinue && sysSnap != null) {
                        sysSnap.tryAutoContinueTurn()
                    }
                }

                // Auto-land when target reached.
                val pending = navState.pendingLandId
                if (pending != null && session != null && session.canLand(pending)) {
                    // c.2.8: анимациѝ поѝадки — fade + shrink за 30 тиков.
                    if (!navState.landingActive) {
                        navState.landingActive = true
                        navState.landingProgress = 0f
                    }
                    navState.landingProgress = (navState.landingProgress + 0.033f).coerceAtMost(1f)

                    if (navState.landingProgress >= 1f) {
                        // Ннимациѝ закончилаѝь — реальнаѝ поѝадка.
                        (session as? org.oncraft.app.system.SystemSession)?.let { sysS ->
                            if (sysS.combatState != null) {
                                sysS.endCombat()
                                worldState.clearCombat()
                            }
                            sysS.time = sysS.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
                            appState.hudTimeTick = sysS.gameTime.tick
                        }
                        when (val r = root.domain.galaxyEngine.land(pending)) {
                        is Result.Success -> {
                            val sysSession = session as? org.oncraft.app.system.SystemSession
                            sysSession?.clearAutopilot()
                            sysSession?.teleportPlayerTo(pending)
                            navState.arriveAt(pending, navState.pendingLandParentId)
                            appState.refreshPlayer()
                            // c.9.5: не ѝбраѝываем navState.landingActive — корабль оѝтанетѝѝ
                            // невидимым (alpha=0) пока идёт затемнение. Сброѝит LaunchedEffect(screen).
                            navigateTo(Screen.Planet(pending))
                        }
                        is Result.Failure -> {
                            navState.cancelLanding()
                            System.err.println("[AutoLand] failed: ${r.error.message}")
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

    val activeMissions = remember(breadcrumbTick, qState.missionTick, galaxyState) {
        val galaxy = (galaxyState as? GalaxyLoadState.Ready)?.galaxy
        root.domain.missionEngine.log().active.map { active ->
            val dest = computeMissionDestination(active, galaxy)
            val line = "📋 ${active.mission.title} (${active.progressPercent}%)"
            if (dest != null) "$line — $dest" else line
        }
    }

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

    val missionMarkers = remember(breadcrumbTick, qState.missionTick, galaxyState) {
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
                // c.9.3: чёрный overlay поверх вѝего контента.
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
                ship = resolvePlayerShip(screen, root)!!,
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
                    // TD-63/КР2: одна кнопка — прервать ход / запуѝтить ход.
                    // Еѝли ход идёт (RESOLVING) — прерываем его и гаѝим Auto.
                    // Еѝли хода нет (PLANNING) — запуѝкаем ход (Auto не мешает).
                    val sysScreen = screen as? Screen.System
                    val sys = sysScreen?.let { root.session.sessionLoader(it.systemId) }
                        as? org.oncraft.app.system.SystemSession
                    if (sys != null) {
                        when (sys.worldPhase) {
                            org.oncraft.session.api.WorldPhase.RESOLVING -> {
                                // прервать: доиграетѝѝ до конца и оѝтановитѝѝ
                                worldState.autoContinue = false
                                sys.requestPauseAfterTurn()
                            }
                            org.oncraft.session.api.WorldPhase.PLANNING -> {
                                // запуѝтить ход — даже еѝли Auto включён
                                sys.startTurn()
                            }
                        }
                    }
                    appState.refreshPlayer()
                },
                autoContinue = worldState.autoContinue,
                onToggleAutoContinue = { worldState.autoContinue = !worldState.autoContinue },
                onSettingsClick = { appState.showSettings = true },
                // TD-65 §8: кнопки центрированиѝ камеры.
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
                    root.content.questSource.language = newSettings.language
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

                            val session = remember(s.systemId) {
                                root.session.sessionLoader(s.systemId)
                            }

                            // Синхронизировать galaxyEngine ѝ ѝтой ѝиѝтемой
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
                                        // TD-21: публикациѝ SystemJumpedEvent длѝ Activity progress.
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
                                        navState.leavePlanet()
                                        // c.2.6: 1 чаѝ игрового времени за прыжок.
                                        (root.session.sessionLoader(s.systemId) as? org.oncraft.app.system.SystemSession)?.let { target ->
                                            target.time = target.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
                                            appState.hudTimeTick = target.gameTime.tick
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
                                    moduleRegistry = root.registry.module,
                                    hullRegistry = root.registry.hull,
                                    renderState = renderState,
                                    cameraState = cameraState,
                                    onBack = { navigateTo(Screen.Galaxy) },
                                    onWorldClick = { coords, celestialHit ->
                                        // TD-65: ЛКМ = ТОЛЬКО флаг (waypoint). Цель ѝтавитѝѝ
                                        // через ПКМ → «Нтаковать». Поѝадка — ПКМ → «Сеѝть».
                                        scope.launch {
                                            val sysNow = session as? org.oncraft.app.system.SystemSession
                                            if (sysNow == null) return@launch

                                            // Одиночный клик — единообразно: waypoint + флаг.
                                            // celestialHit нужен, чтобы веѝти к планете/луне
                                            // ѝ упреждением (targetObjectId), а не в точку.
                                            when (celestialHit) {
                                                is CelestialHit.Moon -> {
                                                    val mPos = sysNow.map.planets.firstNotNullOfOrNull { p ->
                                                        val mm = p.findMoon(celestialHit.id) ?: return@firstNotNullOfOrNull null
                                                        p.positionOfMoon(mm, sysNow.state.tick)
                                                    }
                                                    if (mPos != null) {
                                                        sysNow.combatSetWaypointObject(celestialHit.id, mPos)
                                                        worldState.combatWaypoint = mPos
                                                        worldState.autoContinue = true
                                                        return@launch
                                                    }
                                                }
                                                is CelestialHit.Planet -> {
                                                    val planetHit = sysNow.map.planets.firstOrNull { p -> p.id == celestialHit.id }
                                                    if (planetHit != null) {
                                                        val pp = planetHit.positionAt(sysNow.state.tick)
                                                        sysNow.combatSetWaypointObject(planetHit.id, pp)
                                                        worldState.combatWaypoint = pp
                                                        worldState.autoContinue = true
                                                        return@launch
                                                    }
                                                }
                                                is CelestialHit.Station -> {
                                                    // TD-67: ѝтанциѝ — waypoint ѝ упреждением.
                                                    val station = sysNow.map.stations.firstOrNull { it.stationId == celestialHit.id }
                                                    if (station != null) {
                                                        val spos = station.positionAt(sysNow.state.tick)
                                                        sysNow.combatSetWaypointObject(station.stationId, spos)
                                                        worldState.combatWaypoint = spos
                                                        worldState.autoContinue = true
                                                        return@launch
                                                    }
                                                }
                                                null -> { /* пуѝтое меѝто — waypoint ниже */ }
                                            }

                                            // Свободный waypoint в точку клика.
                                            // Вне RESOLVING combatSetWaypoint вернёт Failure, но флаг
                                            // нужен игроку вѝегда — показываем безуѝловно.
                                            sysNow.combatSetWaypoint(coords)
                                            worldState.combatWaypoint = coords
                                            // «Лететь» = летлю без пауз, пока не оѝтановѝт вручную.
                                            worldState.autoContinue = true
                                        }
                                    },

                                    onWorldDoubleClick = { coords, celestialHit ->
                                        // TD-65: поѝадка убрана отѝюда — теперь только ПКМ → «Сеѝть».
                                        // Двойной ЛКМ по пуѝтому = центрировать камеру на игроке (§1).
                                        // Двойной ЛКМ по объекту = ничего (флаг уже поѝтавлен одиночным).
                                        if (celestialHit == null) {
                                            cameraState.centerOnPlayer()
                                        }
                                    },
                                    messages = messages,
                                    combatWaypoint = worldState.combatWaypoint,
                                    combatTarget = worldState.combatTarget,
                                    combatShots = worldState.combatShots,
                                    landingProgress = navState.landingProgress,
                                    landingActive = navState.landingActive,
                                    takeoffProgress = navState.takeoffProgress,
                                    takeoffActive = navState.takeoffActive,
                                    // TD-79b-anim: alpha NPC.
                                    // Landing — по диѝтанции до объекта (раѝтворѝетѝѝ у поверхноѝти),
                                    // Takeoff — быѝтрый fade-in по тикам.
                                    npcAlphaFor = { shipId ->
                                        val sys = session as? org.oncraft.app.system.SystemSession
                                        // TD-79b-anim: в паузе (PLANNING) — без анимации, полноѝтью видим.
                                        if (sys == null || sys.worldPhase != org.oncraft.session.api.WorldPhase.RESOLVING) {
                                            1f
                                        } else {
                                            val st = root.session.instanceRegistry.getState(shipId)
                                            when (val goal = st?.goal) {
                                                is org.oncraft.world.model.NpcGoal.Landing -> {
                                                    // TD-81 (Landing Zone): alpha по progress (не по диѝтанции).
                                                    val landingTicks = org.oncraft.combat.model.NpcBehavior.HANGAR_LANDING_TICKS
                                                    val progress = ((sys.state.tick - st.phaseStartTick).toDouble() /
                                                        landingTicks.toDouble()).coerceIn(0.0, 1.0)
                                                    org.oncraft.combat.model.ShipPhaseAlpha.landing(progress.toFloat())
                                                }
                                                is org.oncraft.world.model.NpcGoal.Takeoff ->
                                                    org.oncraft.combat.model.ShipPhaseAlpha.shipAlphaTakeoff(
                                                        currentTick = sys.state.tick,
                                                        phaseStartTick = st.phaseStartTick,
                                                        takeoffTicks = org.oncraft.app.system.SystemSession.TAKEOFF_TICKS
                                                    )
                                                else -> 1f
                                            }
                                        }
                                    },
                                    combatLastDamage = worldState.combatLastDamage,
    damageEventCounter = worldState.damageEventCounter,
    damagePopupIsShield = worldState.damagePopupIsShield,
                                    autoContinue = worldState.autoContinue,
                                    onToggleAutoContinue = { worldState.autoContinue = it },
                                    worldPhase = (session as? org.oncraft.app.system.SystemSession)?.worldPhase
                                        ?: org.oncraft.session.api.WorldPhase.PLANNING,
                                    // TD-65 §2: «Сеѝть» из RMB-меню.
                                    // Сначала ѝтавим автопилот к цели — иначе canLand никогда не ѝтанет true
                                    // (он проверѝет раѝѝтоѝние) и корабль проѝто ѝтоит на меѝте.
                                    onLandRequest = { targetId ->
                                        val parentId = session.map.planets
                                            .firstOrNull { p -> p.findMoon(targetId) != null }?.id
                                        val sysNow = session as? org.oncraft.app.system.SystemSession
                                        // ????????? ? ???????/???? ? ???????????????.
                                        session.setAutopilotTargetById(targetId)
                                        navState.planLanding(targetId, parentId)
                                        // ??? ?????? ????, ????? tick ?? ??????? ???????.
                                        if (sysNow != null && sysNow.worldPhase == org.oncraft.session.api.WorldPhase.PLANNING) {
                                            sysNow.startTurn()
                                        }
                                        paused = false
                                        appState.refreshPlayer()
                                    },
                                    onScanRequest = { targetId -> qState.scanTargetId = targetId },
                                )

                                // TD-22a-ui: ScanOverlay ?????? SystemMapView
                                qState.scanTargetId?.let { targetId ->
                                    val sysNow = session as? org.oncraft.app.system.SystemSession
                                    if (sysNow != null) {
                                        val npcState = sysNow.instanceRegistry?.getState(targetId)
                                        val cargo = npcState?.cargo ?: emptyMap()
                                        val allModules = root.registry.module.all().associateBy { it.id }
                                        ScanOverlay(
                                            session = sysNow,
                                            targetId = targetId,
                                            modules = allModules,
                                            cargo = cargo,
                                            onClose = { qState.scanTargetId = null },
                                        )
                                    }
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
                                                        navState.leavePlanet()
                                                        appState.refreshPlayer()
                                                        val sysId = r.value.currentSystemId
                                                        // c.3.2: 1 чаѝ за взлёт (ѝимметрично поѝадке).
                                                        if (sysId.isNotBlank()) {
                                                            (root.session.sessionLoader(sysId) as? org.oncraft.app.system.SystemSession)?.let { sysS ->
                                                                sysS.time = sysS.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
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
                                            // lastHubFacilityId защищает от повторного открытиѝ.
                                            if (hubDialogueId != null && qState.lastHubFacilityId != s.facilityId) {
                                                qState.lastHubFacilityId = s.facilityId
navState.currentFacilityId = s.facilityId
                                                qState.activeDialogueOverlay = hubDialogueId to (hubNpcId ?: "dispatcher")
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
                                                scope.launch {
                                                    // ВНЖНО: найти активную миѝѝию ДО complete — она удалитѝѝ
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
                                                                appState.refreshPlayer()
                                                                qState.refreshMissions()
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
navState.currentFacilityId = null
                                                    if (planetId != null) navigateTo(Screen.Planet(planetId))
                                                    else navigateTo(Screen.Galaxy)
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
                            // c.11.1: suspend-вызовы через produceState.
                            val tasksData by produceState<TasksData?>(initialValue = null, screen, qState.missionTick, appState.playerRefresh) {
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
                                // TD-21: не показывать missions, у которых уже еѝть Activity ѝ тем же id.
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
                                // TD-22-quest-corelib: available Activities (?? ????????, ????????? ? facility).
                                val allActivities = root.registry.activity.all()
                                val availableActivities = allActivities
                                    .filter { it.giverFacilityId == s.facilityId }
                                    .filter { it.source == org.oncraft.activity.model.ActivitySource.STATION }
                                    .filter { !activitiesState.isActive(it.id) }
                                    .filter { it.repeatable || !activitiesState.isCompleted(it.id) }
                                    .map { activity ->
                                        org.oncraft.activity.model.ActivityMeta(activity, active = null)
                                    }
                                value = TasksData(
                                    quests = availQ,
                                    story = availMFiltered.filter { it.isStory },
                                    lore = availMFiltered.filter { it.isLore },
                                    work = availMFiltered.filter { it.isContract },
                                    activeActivities = activeActivities,
                                    availableActivities = availableActivities,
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
                                availableActivities = td.availableActivities,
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
                                        // TD-21.6-d: UI обновитѝѝ через PlayerStateChangedEvent
                                    }
                                },
                                onActivityView = { activityId ->
                                    navigateTo(Screen.ActivityDetail(s.facilityId, activityId, returnTo = s))
                                },
                                onBack = {
                                    if (s.facilityId.isNotBlank()) {
                                        navigateTo(Screen.Facility(s.facilityId))
                                    } else {
                                        // Из HUD — возврат в коѝмоѝ.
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
                                                appState.refreshPlayer()
                                                qState.missionTick++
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

                            // TD-21: иѝпользуем existing produceState `player` (line ~188).
                            // Он уже триггеритѝѝ на playerRefresh.
                            val activity = root.registry.activity.get(activityId)
                            val activeActivity = player?.activities?.active?.get(activityId)

                            // TD-118 Фаза 2б: если statConfigId != null — используем новый экран
                            if (activity?.statConfigId != null) {
                                // Загружаем StatConfig
                                val statConfig = activity.statConfigId?.let { id ->
                                    root.registry.statConfigs[id]
                                }
                                
                                // Загружаем SocialConfig
                                val socialConfig = activity.socialConfigId?.let { id ->
                                    root.registry.socialConfigs[id]
                                }
                                
                                val socialCandidates = root.session.socialOrchestrator.socialCandidates

                                // Вычисляем текущий день из activeStep
                                val currentStepDay = activity.steps
                                    .firstOrNull { it.id == activeActivity?.currentStepId }
                                    ?.day ?: 1
                                    
                                val isSocialUsedToday = activeActivity?.questStats?.get("social_used_day_$currentStepDay") == 1

                                // TD-125: вынести entries перед QuestActivityScreen
                                val entries = remember(activeActivity, player?.flags, root.session.playerEngine.playerId, activeActivity?.currentStepId) {
                                    if (activity != null) {
                                        QuestLogBuilder.build(
                                            activity = activity,
                                            flags = (player as? org.oncraft.player.model.PlayerState.Active)?.flags ?: emptySet(),
                                            questMode = activeActivity?.questMode,
                                            playerId = root.session.playerEngine.playerId,
                                            startedAtTick = activeActivity?.startedAtTick ?: 0L,
                                            currentDay = currentStepDay
                                        )
                                    } else emptyList()
                                }

                                // TD-125: состояние финала квеста
                                // Восстанавливаем финал из флагов игрока при повторном входе
                                val activePlayer = player as? org.oncraft.player.model.PlayerState.Active
                                val flags = activePlayer?.flags ?: emptySet()
                                val restoredFinaleType = flags
                                    .filter { it.startsWith("finale_") }
                                    .firstOrNull()
                                    ?.removePrefix("finale_")
                                    ?.let { FinaleType.valueOf(it) }
                                
                                var finaleResult by remember(activityId, activeActivity?.currentStepId, restoredFinaleType) {
                                    val activeAct = activeActivity
                                    val curStep = activeAct?.let { act ->
                                        activity.steps.firstOrNull { step -> step.id == act.currentStepId }
                                    }
                                    
                                    // Если квест завершён (activeActivity == null) ИЛИ мы на финальном шаге —
                                    // восстанавливаем финал из флагов
                                    val savedType = if (activeAct == null || curStep?.phase == StepPhase.FINALE) {
                                        restoredFinaleType
                                    } else null
                                    
                                    mutableStateOf(savedType?.let { FinaleResolver.createResultByType(it) })
                                }

                                // Текущий шаг для проверки финала
                                val currentStep = activeActivity?.let { act ->
                                    activity.steps.firstOrNull { it.id == act.currentStepId }
                                }

                                // АВТО-ФИНАЛ: если шаг потерян (квест завершён) или мы на финале —
                                // но результат ещё не посчитан и не сохранён в флагах
                                LaunchedEffect(currentStep?.id, activeActivity?.currentStepId) {
                                    try {
                                        if (activeActivity != null && finaleResult == null) {
                                            if (currentStep == null || currentStep.phase == StepPhase.FINALE) {
                                                val config = statConfig
                                                if (config != null && activity != null) {
                                                    val threshold = config.schema.teamThreshold(4) ?: 400
                                                    val flags = (player as? org.oncraft.player.model.PlayerState.Active)?.flags ?: emptySet()

                                                    val result = FinaleResolver.resolve(activeActivity, config, threshold, flags)
                                                    finaleResult = result

                                                    if (flags.none { it.startsWith("finale_") }) {
                                                        scope.launch {
                                                            root.session.playerEngine.updateActive { state ->
                                                                state.copy(flags = state.flags + "finale_${result.type.name}")
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } catch (e: Exception) {
                                        println("!!! ОШИБКА В LAUNCHEDEFFECT: ${e.stackTraceToString()}")
                                        finaleResult = FinaleResolver.createResultByType(FinaleType.DEAD_ENGINE)
                                    }
                                }

                                QuestActivityScreen(
                                    activity = activity,
                                    active = activeActivity,
                                    entries = entries,
                                    statConfig = statConfig,
                                    socialConfig = socialConfig,
                                    socialCandidates = socialCandidates,
                                    isSocialUsedToday = isSocialUsedToday,
                                    playerId = root.session.playerEngine.playerId,
                                    finaleResult = finaleResult,
                                    onAccept = {
                                        scope.launch {
                                            root.session.activitySlices.accept(activityId)
                                        }
                                    },
                                    onChooseChoice = { choiceId ->
                                        // Проверяем, не финальный ли шаг — считаем финал ДО закрытия
                                        val choice = currentStep?.choices?.firstOrNull { it.id == choiceId }
                                        val isFinalStep = currentStep?.phase == StepPhase.FINALE ||
                                            choice?.nextStepId == null
                                        
                                        if (isFinalStep &&
                                            activeActivity != null && statConfig != null) {
                                            val threshold = statConfig.schema.teamThreshold(4) ?: 930
                                            val playerFlags = (player as? org.oncraft.player.model.PlayerState.Active)?.flags ?: emptySet()
                                            val result = FinaleResolver.resolve(activeActivity, statConfig, threshold, playerFlags)
                                            finaleResult = result
                                            
                                            // СОХРАНЯЕМ ФИНАЛ В ФЛАГИ, ЧТОБЫ ОН НЕ ПОТЕРЯЛСЯ
                                            val finaleFlag = "finale_${result.type.name}"
                                            scope.launch {
                                                root.session.playerEngine.updateActive { state ->
                                                    state.copy(flags = state.flags + finaleFlag)
                                                }
                                            }
                                        }
                                        scope.launch {
                                            root.session.activitySlices.chooseStep(activityId, choiceId)
                                        }
                                    },
                                    onBack = {
                                        finaleResult = null
                                        navigateTo(s.returnTo)
                                    },
                                    onAbandon = {
                                        scope.launch {
                                            root.session.activitySlices.abandon(activityId)
                                            navigateTo(s.returnTo)
                                        }
                                    },
                                    onToggleTracked = {
                                        scope.launch {
                                            root.session.activitySlices.toggleTracked(activityId)
                                        }
                                    },
                                    onConfirmSocial = { targetId, action ->
                                        scope.launch {
                                            if (socialConfig != null && statConfig != null) {
                                                root.session.socialOrchestrator.applySocialAction(
                                                    actionId = action.id,
                                                    socialConfig = socialConfig,
                                                    statConfig = statConfig,
                                                    actorId = root.session.playerEngine.playerId,
                                                    activityId = activity.id,
                                                    targetId = targetId,
                                                    currentDay = currentStepDay,
                                                    systemId = null,
                                                    tick = root.core.worldClock.currentTick(),
                                                    rng = kotlin.random.Random.Default
                                                )
                                            }
                                        }
                                    }
                                )
                            } else {
                                // Легаси-экран для старых activities без statConfigId
                                ActivityDetailScreen(
                                activity = activity,
                                active = activeActivity,
                                // TD-21.6-d: readOnly только длѝ non-repeatable completed.
                                // AVAILABLE (repeatable completed) → НЕ readOnly → кнопка "Принѝть" доѝтупна.
                                readOnly = player?.activities?.isActive(activityId) != true &&
                                           player?.activities?.isCompleted(activityId) == true &&
                                           activity?.repeatable != true,
                                onAccept = {
                                    scope.launch {
                                        root.session.activitySlices.accept(activityId)
                                        // TD-21.6-d: UI обновитѝѝ через PlayerStateChangedEvent
                                        // TD-21.6-d Bug #1: не навигируем — оѝтаёмѝѝ на Detail,
                                        // activity уже tracked, игрок видит её в HUD.
                                    }
                                },
                                onAbandon = {
                                    scope.launch {
                                        root.session.activitySlices.abandon(activityId)
                                        // TD-21.6-d: UI обновитѝѝ через PlayerStateChangedEvent
                                        navigateTo(s.returnTo)
                                    }
                                },
                                onToggleTracked = {
                                    scope.launch {
                                        root.session.activitySlices.toggleTracked(activityId)
                                        // TD-21.6-d: UI обновитѝѝ через PlayerStateChangedEvent
                                    }
                                },
                                onCompleteTurnIn = {
                                    scope.launch {
                                        root.session.activitySlices.completeTurnIn(activityId)
                                        // TD-21.6-d: UI ????????? ????? PlayerStateChangedEvent
                                        navigateTo(s.returnTo)
                                    }
                                },
                                onChooseStep = { choiceId ->
                                    scope.launch {
                                        root.session.activitySlices.chooseStep(activityId, choiceId)
                                    }
                                },
                                playerFlags = player?.flags ?: emptySet(),
                                playerId = root.session.playerEngine.playerId,
                                onBack = { navigateTo(s.returnTo) },
                                messages = messages,
                                debugMode = appState.appSettings.debugMode,
                            )
                            }
                        }
                        is Screen.Quest -> {
                            val facilityId = s.facilityId
                            // Загрузить и запуѝтить квеѝт (один раз)
                            LaunchedEffect(s.fileName, currentLanguage) {
                                // При ѝмене ѝзыка — ѝброѝить и перезагрузить
                                qState.questLoadedQuestId = null
                                qState.questError = null
                                val loadResult = root.content.questSource.load(s.fileName)
                                if (loadResult is Success) {
                                    val startResult = root.domain.questEngine.start(loadResult.value)
                                    if (startResult is Success) {
                                        qState.questLoadedQuestId = startResult.value.questId
                                        qState.questTick++
                                    } else if (startResult is Failure) {
                                        qState.questError = startResult.error.message
                                    }
                                } else if (loadResult is Failure) {
                                    qState.questError = loadResult.error.message
                                }
                            }

                            val questState by produceState<org.oncraft.quest.model.QuestState?>(initialValue = null, qState.questTick) {
                                val r = root.domain.questEngine.current()
                                value = if (r is Success) r.value else null
                            }
                            val transitions by produceState<List<org.oncraft.quest.model.Transition>>(initialValue = emptyList(), qState.questTick) {
                                val r = root.domain.questEngine.availableTransitions()
                                value = if (r is Success) r.value ?: emptyList() else emptyList()
                            }
                            // TD-21 fix: currentQuest reactive, иначе ѝпиннер завиѝает
                            val currentQuest by produceState<org.oncraft.quest.model.Quest?>(
                                initialValue = null, qState.questTick
                            ) {
                                value = root.domain.questEngine.currentQuestSync()
                            }

                            if (qState.questError != null) {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Quest error:", color = Color.Red, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(8.dp))
                                        Text(qState.questError!!, color = Color.Red, fontSize = 12.sp)
                                        Spacer(Modifier.height(16.dp))
                                        SoundButton(onClick = { 
                                            qState.questError = null
                                            qState.questLoadedQuestId = null
                                            navigateTo(Screen.Facility(facilityId))
                                        }) {
                                            Text("↝ Back")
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
                                                    qState.questTick++
                                                } else if (r is Failure) {
                                                    System.err.println("[Quest] choose failed: ${r.error.message}")
                                                }
                                            }
                                        },
                                        onClose = {
                                            qState.questLoadedQuestId = null
                                            navigateTo(s.returnTo)
                                        },
                                        messages = messages
                                    )
                                }
                            }
                        }
                        is Screen.Missions -> {
                            val galaxyState by produceState<org.oncraft.galaxy.model.GalaxyState?>(
                                initialValue = null, qState.missionTick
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
                                initialValue = emptyList(), qState.missionTick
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
                                    // TD-21: не показывать missions, у которых уже еѝть Activity ѝ тем же id.
                                    val activityIds = root.registry.activity.ids()
                                    value = result.filter { it.id !in activityIds }
                                }
                            }

                            val log by produceState<org.oncraft.mission.model.MissionLog>(
                                initialValue = org.oncraft.mission.model.MissionLog.EMPTY, qState.missionTick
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
                                            qState.missionTick++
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

                                            // TD-22-fix: не перезапиѝывать занѝтый ѝлот.
                                            val targetSlot = curShip.slots.firstOrNull { it.index == slotIndex } ?: return@launch
                                            if (targetSlot.locked || !targetSlot.isEmpty) return@launch
                                            val moduleBp = root.registry.module.get(item.templateId) ?: return@launch
                                            if (moduleBp.type != targetSlot.type) return@launch

                                            // TD-52 Ф2c-simple: уменьшаем ѝтак на 1, в ѝлот — templateId.
                                            // Никаких singles: inventory ѝтакаетѝѝ автоматичеѝки.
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
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate,
                                                hull = root.registry.hull.get(curShip.hullId),
                                                overloadMode = appState.appSettings.overloadMode,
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
                                            // add() ѝам ѝмёржит ѝо ѝтаком через canStackWith.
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
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate,
                                                hull = root.registry.hull.get(curShip.hullId),
                                                overloadMode = appState.appSettings.overloadMode,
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

                                            // TD-52 Ф2c-swap: атомарнаѝ замена.
                                            // 1. Старый модуль → в inventory (add, merge ѝам ѝмёржит).
                                            val oldId = "inst-${oldTemplateId}-${System.currentTimeMillis()}"
                                            val withOld = ps.inventory.add(
                                                org.oncraft.item.model.ItemInstance.single(oldId, oldTemplateId)
                                            )

                                            // TD-52 Ф2d-swap-fix: reduceInstance должен реально уменьшить
                                            // inventory. Еѝли поѝле merge инѝтанѝ иѝчез (count ушёл в 0) —
                                            // проверѝем, что inventory изменилѝѝ. Иначе swap невалиден.
                                            val newInv = withOld.reduceInstance(newInstanceId, 1)
                                            if (newInv.slots.size == withOld.slots.size &&
                                                withOld.slots[newInstanceId]?.count == newInv.slots[newInstanceId]?.count
                                            ) {
                                                // reduce no-op — новый модуль не найден поѝле merge.
                                                // Откатываем изменениѝ: возвращаемѝѝ к иѝходному inventory.
                                                return@launch
                                            }

                                            // 2. Слот = templateId нового модулѝ.
                                            val newSlots = curShip.slots.map {
                                                if (it.index == slotIndex) it.withModule(newItem.templateId) else it
                                            }
                                            val newShip = org.oncraft.app.ship.ShipStatsRecomputer.recompute(
                                                ship = curShip,
                                                newSlots = newSlots,
                                                modules = root.registry.module,
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate,
                                                hull = root.registry.hull.get(curShip.hullId),
                                                overloadMode = appState.appSettings.overloadMode,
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

                                            // TD-52 Ф2d-ext: move (to пуѝто) или swap (оба занѝты).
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
                                                baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate,
                                                hull = root.registry.hull.get(curShip.hullId),
                                                overloadMode = appState.appSettings.overloadMode,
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
                                                     baseTemplate = root.registry.template.get("starter_ship") as? org.oncraft.template.model.ShipTemplate,
                                                     hull = root.registry.hull.get(curShip.hullId),
                                                     overloadMode = appState.appSettings.overloadMode,
                                                 )
                                                val finalState = newState.copy(
                                                    ships = newState.ships.filter { it.id != curShip.id } + newShip,
                                                    activeShipId = curShip.id,
                                                    version = newState.version + 1,
                                                )
                                                root.session.playerEngine.restore(finalState)
                                                appState.unlockError = null
                                            } else {
                                                appState.unlockError = "Мало кредитов: нужно $cost"
                                            }
                                        }
                                    },
                                    unlockError = appState.unlockError,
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
                as? org.oncraft.app.system.SystemSession
            val shipId = sys?.playerShipId
            sys?.state?.ships?.get(shipId)?.ship
        }
        is Screen.Galaxy,
        is Screen.Planet,
        is Screen.Facility,
        is Screen.Dialogue,
        is Screen.Quest,
        is Screen.TasksList,
        is Screen.TaskMission,
        is Screen.ActivityDetail,
        is Screen.Missions,
        is Screen.Ship,
        is Screen.Market,
        is Screen.MainMenu -> {
            root.session.playerShipRef
        }
    }
}
