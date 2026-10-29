package org.oncraft.ui.desktop.system

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.core.errors.Result
import org.oncraft.space.model.hit.CelestialHit
import org.oncraft.ui.desktop.ScanOverlay
import org.oncraft.ui.desktop.SystemMapView
import org.oncraft.ui.desktop.combat.CombatHandlers
import org.oncraft.ui.desktop.combat.WeaponChip
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.render.CameraState
import org.oncraft.ui.desktop.render.RenderState
import org.oncraft.ui.desktop.state.GalaxyLoadState
import org.oncraft.ui.desktop.world.MapTool
import org.oncraft.ui.desktop.world.NavigationState
import org.oncraft.ui.desktop.world.QuestDialogueState
import org.oncraft.ui.desktop.world.SystemViewState
import org.oncraft.ui.desktop.world.TransferNotice
import org.oncraft.ui.desktop.world.AppShellState

/**
 * Экран системы: карта, бой, прицеливание оружием и сканер.
 *
 * ## Почему вынесено из Main.kt
 *
 * Блок занимал 342 строки внутри `when (screen)` и содержал самую плотную
 * логику интерфейса: обработку кликов по мирам, режимы инструментов
 * (сканить/наводить), список оружия и переходы фазы мира. Держать это
 * в одном файле с навигацией значило, что любая правка боя или навигации
 * касается одного и того же места.
 *
 * ## Что здесь важно не перепутать
 *
 * - `session` создаётся через `remember(s.systemId)` — при смене системы
 *   карта пересобирается, а не переиспользует старую сессию.
 * - Синхронизация `galaxyEngine` идёт в `LaunchedEffect`, потому что
 *   `restore` — suspend и меняет состояние движка.
 * - `weaponChips` читает `worldState.combatRevision`: `combatState` живёт
 *   в домене и не является Compose-состоянием, поэтому без явного чтения
 *   бейджи оружия остались бы на старом плане.
 */
@Composable
internal fun SystemScreenHost(
    root: RootSlices,
    appState: AppShellState,
    scope: CoroutineScope,
    screen: Screen,
    systemId: String,
    galaxyState: GalaxyLoadState,
    messages: org.oncraft.i18n.Messages,
    navState: NavigationState,
    qState: QuestDialogueState,
    worldState: SystemViewState,
    cameraState: CameraState,
    renderState: RenderState,
    navigateTo: (Screen) -> Unit,
    onPaused: (Boolean) -> Unit,
) {
    val session = remember(systemId) {
        root.session.sessionLoader(systemId)
    }

    // Лента прыжков/деспавнов в HUD: домен сообщает — UI показывает.
    // Сбрасываем на смене сессии, чтобы не тащить события прошлой системы.
    androidx.compose.runtime.DisposableEffect(session) {
        (session as? org.oncraft.app.system.SystemSession)?.transferNoticeSink =
            { shipId, destination, tick ->
                worldState.addTransferNotice(
                    TransferNotice(
                        shipLabel = shipId.substringBefore('-').ifEmpty { shipId },
                        destination = destination,
                        tick = tick,
                    )
                )
            }
        onDispose {
            (session as? org.oncraft.app.system.SystemSession)?.transferNoticeSink = null
        }
    }

    // TD-109c fix: `worldPhase` живёт в домене как обычный `var`, а не Compose state.
    // Опрашиваем его на каждом кадре и сообщаем UI о переходе — иначе после хода
    // панель оружия остаётся на устаревшем плане (баг «не могу навестись»).
    val phaseProbe = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(session) {
        while (true) {
            val sysPhase = (session as? org.oncraft.app.system.SystemSession)?.worldPhase
            if (sysPhase != null) worldState.syncWorldPhase(sysPhase)
            androidx.compose.runtime.withFrameNanos { }
        }
    }
    @Suppress("UNUSED_EXPRESSION") phaseProbe.value

    // Синхронизировать galaxyEngine с этой системой
    LaunchedEffect(systemId) {
        val readyGalaxy = galaxyState as? GalaxyLoadState.Ready
        if (readyGalaxy != null) {
            val current = (root.domain.galaxyEngine.current() as? Result.Success)?.value
            val fromSystemId = current?.currentSystemId ?: ""
            val newState = org.oncraft.galaxy.model.GalaxyState.Active(
                galaxyId = readyGalaxy.galaxy.id,
                currentSystemId = systemId,
                currentPlanetId = null,
                currentFacilityId = null,
                fuel = current?.fuel ?: readyGalaxy.galaxy.startFuel,
                visitedSystemIds = (current?.visitedSystemIds ?: emptySet()) + systemId
            )
            val restored = root.domain.galaxyEngine.restore(readyGalaxy.galaxy, newState)
            if (restored is Result.Failure) {
                System.err.println("[Galaxy] restore failed: ${restored.error.message}")
            } else {
                // TD-20.7a: прыжок = выход из ПРЕЖНЕЙ системы. Сохраняем её NPC
                // в дескрипторы до того, как она перестанет быть активной.
                if (fromSystemId.isNotBlank() && fromSystemId != systemId) {
                    runCatching { root.session.dematerializeSystem(fromSystemId) }
                        .onFailure { System.err.println("[LOD] dematerialize failed: ${it.message}") }
                }
                // TD-21: публикация SystemJumpedEvent для Activity progress.
                if (fromSystemId.isNotBlank() && fromSystemId != systemId) {
                    root.core.eventBus.publish(
                        org.oncraft.event.model.SystemJumpedEvent(
                            eventId = org.oncraft.event.model.EventFactory.nextId(),
                            timestampMs = org.oncraft.event.model.EventFactory.now(),
                            fromSystemId = fromSystemId,
                            toSystemId = systemId,
                            fuelCost = 0,
                            fuelLeft = newState.fuel
                        )
                    )
                }
                navState.leavePlanet()
                // c.2.6: 1 час игрового времени за прыжок.
                (root.session.sessionLoader(systemId) as? org.oncraft.app.system.SystemSession)?.let { target ->
                    target.time = target.time.advance(org.oncraft.tick.model.GameTime.SECONDS_PER_HOUR)
                    appState.hudTimeTick = target.gameTime.tick
                    onPaused(true)
                }
            }
        }
    }

    if (session == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Failed to load system: $systemId", color = Color.Red)
        }
        return
    }

    // Отладочный оверлей по F3.
    var debugOverlay by remember { mutableStateOf(false) }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.F3) {
                debugOverlay = !debugOverlay
                true
            } else {
                false
            }
        },
    ) {
        SystemMapView(
            session = session,
            assetRegistry = root.registry.asset,
            moduleRegistry = root.registry.module,
            hullRegistry = root.registry.hull,
            renderState = renderState,
            cameraState = cameraState,
            debugOverlay = debugOverlay,
            // ACTIVITY Фаза 6: подсказка квеста («что делать») — рисуется
            // поверх небесных тел. Приходит из `QuestHintEvent`
            // в подписке `Main.kt`.
            questMarker = worldState.questMarker,
            // Оторванные детали: позиция берётся из корабля в рендере,
            // поэтому здесь передаётся только факт отрыва.
            debris = worldState.debris,
            // TD-109c fix: прогресс залпа нужен звуку в Main.kt.
            onVolleyProgress = { worldState.volleyElapsedTicks = it },
            // TD-20.7a: перед выходом из системы сохраняем состояние NPC
            // в дескрипторы — иначе урон и смена груза забываются.
            onBack = {
                runCatching { root.session.dematerializeSystem(systemId) }
                    .onFailure { System.err.println("[LOD] dematerialize failed: ${it.message}") }
                navigateTo(Screen.Galaxy)
            },
            onWorldClick = { coords, celestialHit ->
                // TD-65: ЛКМ = ТОЛЬКО флаг (waypoint). Цель ставится
                // через ПКМ → «Атаковать». Посадка — ПКМ → «Сесть».
                scope.launch {
                    val sysNow = session as? org.oncraft.app.system.SystemSession
                    if (sysNow == null) return@launch

                    // Одиночный клик — единообразно: waypoint + флаг.
                    // celestialHit нужен, чтобы вести к планете/луне
                    // с упреждением (targetObjectId), а не в точку.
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
                            // TD-67: станции — waypoint с упреждением.
                            val station = sysNow.map.stations.firstOrNull { it.stationId == celestialHit.id }
                            if (station != null) {
                                val spos = station.positionAt(sysNow.state.tick)
                                sysNow.combatSetWaypointObject(station.stationId, spos)
                                worldState.combatWaypoint = spos
                                worldState.autoContinue = true
                                return@launch
                            }
                        }
                        null -> { /* пустое место — waypoint ниже */ }
                    }

                    // Свободный waypoint в точку клика.
                    // Вне RESOLVING combatSetWaypoint вернёт Failure, но флаг
                    // нужен игроку всегда — показываем безусловно.
                    sysNow.combatSetWaypoint(coords)
                    worldState.combatWaypoint = coords
                    // «Лететь» = летим без пауз, пока не остановит вручную.
                    worldState.autoContinue = true
                }
            },

            onWorldDoubleClick = { _, celestialHit ->
                // TD-65: посадка убрана отсюда — теперь только ПКМ → «Сесть».
                // Двойной ЛКМ по пустому = центрировать камеру на игроке (§1).
                // Двойной ЛКМ по объекту = ничего (флаг уже поставлен одиночным).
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
            // Landing — по дистанции до объекта (растворяется у поверхности),
            // Takeoff — быстрый fade-in по тикам.
            npcAlphaFor = { shipId ->
                val sys = session as? org.oncraft.app.system.SystemSession
                // TD-79b-anim: в паузе (PLANNING) — без анимации, полностью видим.
                if (sys == null || sys.worldPhase != org.oncraft.session.api.WorldPhase.RESOLVING) {
                    1f
                } else {
                    val st = root.session.instanceRegistry.getState(shipId)
                    when (st?.goal) {
                        is org.oncraft.world.model.NpcGoal.Landing -> {
                            // TD-81 (Landing Zone): alpha по progress (не по дистанции).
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
            weaponPanelOpen = worldState.weaponPanelOpen,
            selectedWeaponSlots = worldState.selectedWeaponSlots,
            activeTool = worldState.activeTool,
            actionBlockReason = worldState.actionBlockReason,
            actionBlockKey = worldState.actionBlockKey,
            onActionBlockExpired = { worldState.actionBlockReason = null },
            transferNotices = worldState.transferNotices,
            onToggleScanTool = {
                // Эксклюзивный режим: сканер отключает оружие.
                worldState.activeTool = if (
                    worldState.activeTool == MapTool.SCAN
                ) {
                    MapTool.NONE
                } else {
                    worldState.weaponPanelOpen = false
                    worldState.selectedWeaponSlots = emptySet()
                    MapTool.SCAN
                }
            },
            onScanShip = { shipId ->
                val sysNow = session as? org.oncraft.app.system.SystemSession
                val pShipId = sysNow?.playerShipId
                val blockReason = if (sysNow != null && pShipId != null) {
                    sysNow.scanBlockReason(pShipId, shipId)
                } else "нет сессии"
                if (blockReason == null) {
                    qState.scanTargetId = shipId
                    worldState.activeTool = MapTool.NONE
                } else {
                    // Не раздуваем меню: одна мигающая строка сверху.
                    worldState.showActionBlock("Сканирование: $blockReason")
                }
            },
            onToolCancelled = {
                // Клик в пустоту в режиме сканера — сброс.
                worldState.clearTool()
            },
            onToggleWeaponPanel = {
                worldState.weaponPanelOpen = !worldState.weaponPanelOpen
                if (worldState.weaponPanelOpen) {
                    // Оружие отключает сканер.
                    worldState.activeTool = MapTool.WEAPON
                } else {
                    worldState.selectedWeaponSlots = emptySet()
                    if (worldState.activeTool == MapTool.WEAPON) {
                        worldState.activeTool = MapTool.NONE
                    }
                }
            },
            onToggleWeaponSelect = { slotIdx ->
                // Множественный выбор: можно взвести сразу
                // несколько оружий и навести их одним кликом.
                val wasSelected = slotIdx in worldState.selectedWeaponSlots
                worldState.selectedWeaponSlots =
                    if (wasSelected) {
                        worldState.selectedWeaponSlots - slotIdx
                    } else {
                        worldState.selectedWeaponSlots + slotIdx
                    }
                // Снятие взведённого гекса также снимает его цель,
                // чтобы можно было перенавести оружие в ноль.
                if (wasSelected) {
                    CombatHandlers.assignWeaponTarget(
                        root = root,
                        appState = appState,
                        screen = screen,
                        slotIndex = slotIdx,
                        targetShipId = null,
                    )
                }
            },
            onAssignWeaponTargets = { slotIdxs, enemyId ->
                // Один вызов на все слоты: бой начинается
                // один раз, наведения пишутся в одно состояние.
                CombatHandlers.assignWeaponTargets(
                    root = root,
                    appState = appState,
                    screen = screen,
                    slotIndexes = slotIdxs,
                    targetShipId = enemyId,
                )
                worldState.showActionBlock(
                    "Оружие наведено: " + slotIdxs.joinToString(", ") { "слот $it" },
                )
                // Снимаем выбор ПОСЛЕ назначения.
                // Раньше оставляли — и игрок, взводя второе оружие,
                // незаметно наводил сразу все (баг «на враге
                // копятся оружия»). Хочешь второе на другого —
                // снова взведи именно его.
                worldState.selectedWeaponSlots = emptySet()
                // combatState — не Compose-состояние: без этого
                // бейджи и гексы остаются на старом плане.
                worldState.bumpCombatRevision()
            },
            onPrimaryHandled = { /* клик ушёл в наведение — waypoint не ставим */ },
            weaponChips = run {
                // Читаем revision, чтобы Compose зарегистрировал
                // зависимость: combatState не является
                // Compose-состоянием.
                worldState.combatRevision
                val sysNow = session as? org.oncraft.app.system.SystemSession
                val rawShips = sysNow?.state
                if (sysNow != null && rawShips != null) {
                    val pShip = sysNow.playerShip()
                    if (pShip != null) {
                        val plan = sysNow.combatState?.plans
                            ?.get(sysNow.playerShipId)
                        root.session.moduleWeaponResolver
                            .weaponsFor(pShip.ship)
                            .map { w ->
                                val slot = pShip.ship.slots
                                    .firstOrNull { it.index == w.slotIndex }
                                val label = run {
                                    val mid = w.moduleId
                                    val abbr = when {
                                        mid.startsWith("laser") -> "LAS"
                                        mid.startsWith("missile") -> "MSL"
                                        mid.startsWith("shield_special") -> "ABL"
                                        else -> mid.take(3).uppercase()
                                    }
                                    abbr + mid.substringAfterLast("_mk", "")
                                }
                                WeaponChip(
                                    slotIndex = w.slotIndex,
                                    label = label,
                                    damage = w.damage,
                                    range = w.range,
                                    usable = slot?.isOperating == true,
                                    targetId = plan?.weaponTargets?.get(w.slotIndex),
                                )
                            }
                    } else emptyList()
                } else emptyList()
            },
            worldPhase = (session as? org.oncraft.app.system.SystemSession)?.worldPhase
                ?: org.oncraft.session.api.WorldPhase.PLANNING,
            // TD-65 §2: «Сесть» из RMB-меню.
            // Сначала ставим автопилот к цели — иначе canLand никогда не станет true
            // (он проверяет расстояние) и корабль просто стоит на месте.
            onLandRequest = { targetId ->
                val parentId = session.map.planets
                    .firstOrNull { p -> p.findMoon(targetId) != null }?.id
                val sysNow = session as? org.oncraft.app.system.SystemSession
                // Посадка в ЛЮБУЮ точку зоны (2026-10-26): автопилот ведём
                // в точку ВНУТРИ ленд-зоны, а не в центр планеты и не на границу.
                //
                // Через `setAutopilotTarget` (а не `combatSetWaypoint`):
                // `combatSetWaypoint` — боевой путь, он сбрасывается при
                // смене фазы боя и не двигает корабль в PLANNING, из-за чего
                // автопилот «не работал» вовсе.
                val landingPoint = sysNow?.nearestLandingPoint(targetId)
                if (sysNow != null && landingPoint != null) {
                    sysNow.setAutopilotTarget(
                        org.oncraft.entity.model.Coordinates(
                            landingPoint.x,
                            landingPoint.y,
                        )
                    )
                    sysNow.startTurn()
                } else {
                    session.setAutopilotTargetById(targetId)
                }
                navState.planLanding(targetId, parentId)
                onPaused(false)
                appState.refreshPlayer()
            },
            onScanRequest = { targetId -> qState.scanTargetId = targetId },
        )

        // TD-22a-ui: ScanOverlay поверх SystemMapView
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
}
