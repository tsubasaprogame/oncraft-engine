package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.combat.model.CombatPhase
import org.oncraft.session.api.FlightSession
import org.oncraft.ui.desktop.render.AssetLoader
import org.oncraft.ui.desktop.render.AssetResolver
import org.oncraft.ui.desktop.render.RenderState
import org.oncraft.ui.desktop.render.CameraState
import org.oncraft.ui.desktop.render.drawRenderStatsOverlay
import org.oncraft.ui.desktop.render.drawShipShadow
import org.oncraft.ui.desktop.render.drawShipRimLight
import org.oncraft.ui.desktop.render.drawEngineMuzzleCone
import org.oncraft.ui.desktop.render.drawLaser
import org.oncraft.ui.desktop.render.LaserAssets
import org.oncraft.ui.desktop.render.ExplosionAssets
import org.oncraft.ui.desktop.render.ExplosionInstance
import org.oncraft.ui.desktop.render.drawExplosion
import org.oncraft.ui.desktop.render.drawShipSplitSquash
import org.oncraft.ui.desktop.render.isFinished
import org.oncraft.ui.desktop.render.loadExplosionSheet
import org.oncraft.ui.desktop.render.exhaustDirection
import org.oncraft.system.state.ShipInSpace
import org.oncraft.i18n.Messages
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.hit.CelestialHit
import org.oncraft.space.model.hit.CelestialScreenInfo
import org.oncraft.space.model.hit.resolveCelestialHit
import org.oncraft.ui.desktop.systemmap.drawGalaxyBackground
import org.oncraft.ui.desktop.systemmap.drawJumpPoints
import org.oncraft.ui.desktop.systemmap.drawStar
import org.oncraft.ui.desktop.systemmap.drawStations
import org.oncraft.ui.desktop.systemmap.celestialPos
import org.oncraft.ui.desktop.systemmap.screenToWorldCoords
import org.oncraft.ui.desktop.systemmap.shipColor
import org.oncraft.ui.desktop.systemmap.toScreen
import org.oncraft.ui.desktop.systemmap.CombatOverlay
import org.oncraft.ui.desktop.systemmap.HoverTooltip
import org.oncraft.ui.desktop.RmbMenuItem
import org.oncraft.ui.desktop.systemmap.RmbMenu
import org.oncraft.ui.desktop.systemmap.buildRmbMenuItems
import org.oncraft.ui.desktop.systemmap.drawSpriteAt
import org.oncraft.ui.desktop.systemmap.resolveHoverTarget

/**
 * TD-109c: длительность анимации одного выстрела в тиках.
 *
 * 9 тиков ≈ 300 мс при 30 Гц — та же длительность, что была до появления
 * очереди залпа. Хранится в тиках, а не в мс, чтобы не разъезжаться
 * со сменой `TickConfig.LOGIC_HZ`.
 */
private const val SHOT_ANIM_TICKS = 9f

/**
 * TD-109c: полная длительность залпа в тиках.
 *
 * Берётся из последнего выстрела: `delayTicks` последнего уже равен
 * «окно минус один шаг». Прибавлять окно целиком не нужно — иначе
 * анимация тянулась бы лишний шаг после последнего луча.
 */
private fun volleyTotalTicks(shots: List<org.oncraft.combat.model.Shot>): Float =
    (shots.maxOfOrNull { it.delayTicks } ?: 0).toFloat()

/** TD-65 §2.5: текст тултипа по id, когда объект уже зафиксирован. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SystemMapView(
    session: FlightSession,
    assetRegistry: org.oncraft.blueprint.engine.AssetRegistry,
    renderState: RenderState,
    cameraState: CameraState,
    onBack: () -> Unit,
    onWorldClick: (org.oncraft.entity.model.Coordinates, CelestialHit?) -> Unit,
    onWorldDoubleClick: (org.oncraft.entity.model.Coordinates, CelestialHit?) -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier,
    combatWaypoint: Coordinates? = null,
    combatTarget: String? = null,
    /** ACTIVITY Фаза 6: маркер цели квеста (подсказка «что делать»). */
    questMarker: org.oncraft.ui.desktop.world.QuestMarker? = null,
    /** Оторванные детали — визуальный след `ModuleDestroyedEvent`. */
    debris: List<org.oncraft.ui.desktop.theme.DebrisFlight> = emptyList(),
    combatShots: List<org.oncraft.combat.model.Shot> = emptyList(),
    landingProgress: Float = 0f,
    landingActive: Boolean = false,
    takeoffProgress: Float = 0f,
    takeoffActive: Boolean = false,
    combatLastDamage: Int = 0,
    damageEventCounter: Int = 0,
    damagePopupIsShield: Boolean = false,
    autoContinue: Boolean = false,
    onToggleAutoContinue: (Boolean) -> Unit = {},
    worldPhase: org.oncraft.session.api.WorldPhase = org.oncraft.session.api.WorldPhase.PLANNING,
    /** Оружия для панели SR2 (пусто — панель покажет «нет оружия»). */
    weaponChips: List<org.oncraft.ui.desktop.combat.WeaponChip> = emptyList(),
    /** Выбранные гексы оружия (готовы к наведению). */
    selectedWeaponSlots: Set<Int> = emptySet(),
    /** Открыта ли панель оружия. */
    weaponPanelOpen: Boolean = false,
    onToggleWeaponPanel: () -> Unit = {},
    onToggleWeaponSelect: (Int) -> Unit = {},
    /** SR2: навести выбранные оружия на корабль под курсором. */
    onAssignWeaponTargets: (slotIndexes: List<Int>, shipId: String) -> Unit = { _, _ -> },
    /** Клик уже обработан панелью оружия — не ставить waypoint. */
    onPrimaryHandled: () -> Unit = {},
    /** Активный инструмент мыши (режим): NONE — waypoint, WEAPON, SCAN. */
    activeTool: org.oncraft.ui.desktop.world.MapTool = org.oncraft.ui.desktop.world.MapTool.NONE,
    /** Режим сканера: клик по кораблю. */
    onScanShip: (shipId: String) -> Unit = {},
    /** Режим отменён кликом в пустоту (сканер). */
    onToolCancelled: () -> Unit = {},
    /** Переключить режим сканера кнопкой. */
    onToggleScanTool: () -> Unit = {},
    /** Почему последнее действие невозможно (красная мигающая надпись). */
    actionBlockReason: String? = null,
    /** Номер показа — перезапуск анимации и таймера. */
    actionBlockKey: Int = 0,
    onActionBlockExpired: () -> Unit = {},
    /** Последние прыжки/исчезновения NPC — для отладки живого мира глазами. */
    transferNotices: List<org.oncraft.ui.desktop.world.TransferNotice> = emptyList(),
    // TD-65 §2: колбэки действий радиального меню, требующие состояния из Main.kt.
    onLandRequest: (String) -> Unit = {},
    onScanRequest: (String) -> Unit = {},
    // TD-79b-anim: alpha NPC во время Landing/Takeoff (1f — вне фаз).
    npcAlphaFor: (shipId: String) -> Float = { 1f },
    moduleRegistry: org.oncraft.blueprint.model.ModuleRegistry? = null,
    hullRegistry: org.oncraft.blueprint.model.HullRegistry? = null,
    debugOverlay: Boolean = false,
    /** TD-109c: публикует прогресс залпа наружу (в тиках) для синхронного звука. */
    onVolleyProgress: (Float) -> Unit = {},
) {
    // Явное чтение Compose state — регистрирует зависимости recompose.
    // Без этого Canvas { } кешируется, prevCelestial/alpha не обновляются.
    val alphaNow = renderState.currentAlpha()
    val tickCounterNow = renderState.tickCounter
    val prevShipsNow = renderState.prevShips
    val prevCelestialNow = renderState.prevCelestial
    val camFollowNow = cameraState.followPlayer

    // Кэш превью пути автопилота. См. `AutopilotPreview`: без него каждый
    // кадр строил до 1200 объектов физики.
    var cachedPathKey by remember { mutableStateOf<String?>(null) }
    var cachedPath by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    val camZoomNow = cameraState.zoom
    val camFreeXNow = cameraState.freeCenterX
    val camFreeYNow = cameraState.freeCenterY

    @Suppress("UNUSED_EXPRESSION") alphaNow
    @Suppress("UNUSED_EXPRESSION") tickCounterNow
    @Suppress("UNUSED_EXPRESSION") prevShipsNow
    @Suppress("UNUSED_EXPRESSION") prevCelestialNow
    @Suppress("UNUSED_EXPRESSION") camFollowNow
    @Suppress("UNUSED_EXPRESSION") camZoomNow
    @Suppress("UNUSED_EXPRESSION") camFreeXNow
    @Suppress("UNUSED_EXPRESSION") camFreeYNow

    // c.4.1 / TD-109c: анимация выстрелов.
    //
    // Раньше был ОДИН прогресс на весь залп — все выстрелы летели в одном
    // кадре. Теперь у каждого свой сдвиг `delayTicks` от начала хода,
    // поэтому храним общий «прошедший тик» и считаем прогресс на месте.
    // `Float.MAX_VALUE` — залп не проигрывается (нет выстрелов или всё
    // уже отрисовано), это же значение использует рендер как стоп-флаг.
    var volleyElapsedTicks by remember {
        mutableStateOf(Float.MAX_VALUE)
    }
    // TD-109c fix: публикуем прогресс наружу (в worldState), чтобы звук в Main.kt
    // мог играть каждый выстрел в свой момент, а не всё разом.
    androidx.compose.runtime.LaunchedEffect(volleyElapsedTicks) {
        onVolleyProgress(volleyElapsedTicks)
    }
    androidx.compose.runtime.LaunchedEffect(combatShots) {
        if (combatShots.isNotEmpty()) {
            // Последний луч заканчивается на `последняя задержка + SHOT_ANIM_TICKS`.
            val endTick = volleyTotalTicks(combatShots) + SHOT_ANIM_TICKS
            val ticksPerNs = org.oncraft.tick.model.TickConfig.LOGIC_HZ / 1_000_000_000.0
            // Залп стартует ровно с нуля: `delayTicks = 0` — первый выстрел сразу.
            volleyElapsedTicks = 0f
            val startNs = System.nanoTime()
            while (volleyElapsedTicks < endTick) {
                androidx.compose.runtime.withFrameNanos { now ->
                    volleyElapsedTicks = ((now - startNs) * ticksPerNs).toFloat()
                }
            }
            volleyElapsedTicks = Float.MAX_VALUE
        } else {
            volleyElapsedTicks = Float.MAX_VALUE
        }
    }

    // c.4.3: вспышка при попадании — 300 мс, расширяющееся кольцо.
    var hitFlashProgress by remember {
        mutableStateOf(1f)
    }
    androidx.compose.runtime.LaunchedEffect(combatLastDamage) {
        if (combatLastDamage > 0) {
            hitFlashProgress = 0f
            val startNs = System.nanoTime()
            val durationNs = 300_000_000L
            while (hitFlashProgress < 1f) {
                androidx.compose.runtime.withFrameNanos { now ->
                    hitFlashProgress = ((now - startNs) / durationNs.toFloat()).coerceIn(0f, 1f)
                }
            }
        } else {
            hitFlashProgress = 1f
        }
    }

    // Взрывы: спрайт-лист boom.png (8x8, 64 кадра), кадр зависит ТОЛЬКО
    // от тика — иначе реплей (TD-230) покажет другой взрыв.
    var explosions by remember { mutableStateOf<List<ExplosionInstance>>(emptyList()) }
    val explosionSheet = remember { loadExplosionSheet(AssetLoader::load) }
    // Спрайт луча: если не найдётся, drawLaser нарисует линию.
    val laserSprite = remember { AssetLoader.load(LaserAssets.PATH) }
    if (explosionSheet == null) {
        System.err.println("[explosion] нет ${ExplosionAssets.SHEET_PATH}, используется заглушка")
    }

    // c.4.5: всплывающие цифры урона.
    val damagePopupAnim = remember { Animatable(1f) }
    var damagePopupWorldPos by remember {
        mutableStateOf<Pair<Float, Float>?>(null)
    }
    var damagePopupText by remember {
        mutableStateOf("")
    }
    androidx.compose.runtime.LaunchedEffect(damageEventCounter) {
        if (damageEventCounter > 0 && combatLastDamage > 0) {
            val tgt = combatTarget?.let { session.state.findShip(it) }
            if (tgt != null) {
                damagePopupWorldPos = tgt.positionFloat
                damagePopupText = "-$combatLastDamage"
                damagePopupAnim.snapTo(0f)
                damagePopupAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 900, easing = LinearEasing)
                )
                damagePopupWorldPos = null
            }
        }
    }

    // TD-65 §2.5: hover-тултип. hoveredTooltipId меняется при движении под курсором,
    // показ — через LaunchedEffect с задержкой 200 мс (не мигает при быстром проносе).
    var hoveredTooltipId by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var hoveredTooltipText by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var hoveredTooltipScreenPos by remember {
        androidx.compose.runtime.mutableStateOf<Offset?>(null)
    }
    var tooltipVisible by remember { androidx.compose.runtime.mutableStateOf(false) }
    var tooltipSizePx by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }

    // TD-65 §2: радиальное RMB-меню.
    // Порядок (инверсия): ПКМ СРАЗУ открывает меню. Если, удерживая ПКМ, двинуть мышь > 8px —
    // меню закрывается и начинается панорама. 8px согласовано с порогом ЛКМ (lmbDragDistance > 8f).
    var rmbMenuVisible by remember { androidx.compose.runtime.mutableStateOf(false) }
    var rmbMenuPos by remember { androidx.compose.runtime.mutableStateOf<Offset?>(null) }
    var rmbMenuItems by remember {
        androidx.compose.runtime.mutableStateOf<List<RmbMenuItem>>(emptyList())
    }
    var rmbMenuSizePx by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }

    // TD-22a-ui-fix: sequence increment на каждый RMB-клик.
    // Без этого LaunchedEffect(rmbMenuVisible) не перезапускается, если меню
    // уже открыто, и показывает устаревший hoveredShip от предыдущего клика.
    var rmbMenuSeq by remember { androidx.compose.runtime.mutableStateOf(0L) }

    // TD-22-engine-visual: cache пламени для плавного fade-in/out.
    val flameAlphaCache = androidx.compose.runtime.remember {
        mutableMapOf<String, Float>()
    }

    // Холдеры для построения меню: заполняются внутри BoxWithConstraints,
    // где доступны celestials и размеры вьюпорта.
    var celestialsForMenu by remember {
        androidx.compose.runtime.mutableStateOf<List<CelestialScreenInfo>>(emptyList())
    }
    var widthPxForMenu by remember { androidx.compose.runtime.mutableStateOf(0f) }
    var heightPxForMenu by remember { androidx.compose.runtime.mutableStateOf(0f) }
    var playerInterpForMenu by remember {
        androidx.compose.runtime.mutableStateOf<Pair<Float, Float>?>(null)
    }

    // TD-65 §2 (инверсия): задержка для меню больше не нужна — оно открывается сразу на Press.

    // Состав меню зависит от объекта под курсором — строим при открытии.
    // celestials/widthPx/heightPx объявлены ниже (внутри BoxWithConstraints),
    // поэтому читаем их через updated-state-холдеры, заполняемые в теле композиции.
    androidx.compose.runtime.LaunchedEffect(rmbMenuSeq) {
        if (rmbMenuVisible) {
            val anchor = rmbMenuPos
            if (anchor != null) {
                rmbMenuItems = buildRmbMenuItems(
                    session = session,
                    cameraState = cameraState,
                    celestials = celestialsForMenu,
                    screenPos = anchor,
                    widthPx = widthPxForMenu,
                    heightPx = heightPxForMenu,
                    playerInterp = playerInterpForMenu,
                    onLandRequest = onLandRequest,
                    onScanRequest = onScanRequest,
                    canInteract = { playerShipId, targetShipId ->
                        (session as? org.oncraft.app.system.SystemSession)
                            ?.canInteract(playerShipId, targetShipId)
                            ?: false
                    },
                )
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(hoveredTooltipId) {
        tooltipVisible = false
        if (hoveredTooltipId != null) {
            kotlinx.coroutines.delay(200L)
            tooltipVisible = true
        }
    }

    val systemMap = session.map
    val rawShips = session.state.ships.values.toList()
    val rawLoot = session.state.lootDrops.toList()
    val playerShipId = session.playerShip()?.shipId
    val tick = session.state.tick
    val density = LocalDensity.current

    // Спавн взрывов: взрыв рождается ровно в момент перехода «жив → мёртв»,
    // а не каждый кадр. Состояние предыдущего кадра храним в remember —
    // без него взрыв появлялся бы заново на каждом пересчёте.
    val aliveSnapshot = remember { mutableMapOf<String, Boolean>() }
    androidx.compose.runtime.LaunchedEffect(tick, rawShips.size) {
        val nowTick = tick.toLong()
        val fresh = mutableListOf<ExplosionInstance>()
        rawShips.forEach { s ->
            val alive = s.ship.isAlive
            if (aliveSnapshot[s.shipId] == true && !alive) {
                fresh += ExplosionInstance(
                    id = "boom-${s.shipId}-$nowTick",
                    x = s.positionFloat.first,
                    y = s.positionFloat.second,
                    startTick = nowTick,
                    sizePx = 90f,
                )
            }
            aliveSnapshot[s.shipId] = alive
        }
        if (fresh.isNotEmpty()) explosions = explosions + fresh
        // Отыгравшие убираем: иначе список растёт всю сессию.
        val alive = explosions.filterNot { it.isFinished(nowTick) }
        if (alive.size != explosions.size) explosions = alive
    }

    BoxWithConstraints(
        modifier.fillMaxSize()
            .background(Color(0xFF0B1020))
            .clipToBounds()
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()

        val playerShipForCam = session.playerShip()
        val playerInterp = playerShipForCam?.let {
            val curPos = RenderState.shipFloatPosition(it)
            renderState.interpolateShipFloat(
                it.shipId,
                curPos
            )
        }
        val playerInterpUpdated by rememberUpdatedState(playerInterp)
        val widthPxUpdated by rememberUpdatedState(widthPx)
        val heightPxUpdated by rememberUpdatedState(heightPx)

        val scale = cameraState.currentScale(
            widthPx, heightPx, systemMap.width, systemMap.height
        )
        val scaleUpdated by rememberUpdatedState(scale)

        // TD-65 §2: холдеры для построения RMB-меню (см. LaunchedEffect выше).
        widthPxForMenu = widthPx
        heightPxForMenu = heightPx
        playerInterpForMenu = playerInterp

        // TD-57: screen-space celestial list, rebuilt each draw frame.
        // Hoisted so pointerInput (below) reads the same instance.
        val celestials = remember { mutableStateListOf<CelestialScreenInfo>() }

        // Измеритель текста для бейджей оружия над целью (SR2-модель).
        val textMeasurerForBadges = androidx.compose.ui.text.rememberTextMeasurer()

        // ACTIVITY Фаза 6 / Д1: замер кадра.
        //
        // Раньше `RenderStats.frameMillis` никто не записывал, и F3 всегда
        // показывал `FPS: 0`: механизм замера был, но не подключён.
        //
        // Замер живёт ЗДЕСЬ, а не в `HologramIcon`: тот — `DrawScope`,
        // а `withFrameMillis` — composable-эффект.
        //
        // `RenderStats` создаётся внутри Canvas на каждый кадр (счётчики
        // локальны), поэтому время передаём снаружи готовым числом.
        val frameMillisState = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            var previous = 0L
            while (true) {
                androidx.compose.runtime.withFrameMillis { now ->
                    if (previous != 0L) {
                        frameMillisState.floatValue = (now - previous).toFloat()
                    }
                    previous = now
                }
            }
        }

        // Превью пути автопилота считается ЗДЕСЬ, а не в `Canvas`.
        //
        // Раньше цикл на 1200 шагов физики шёл внутри тела `Canvas`, то есть
        // на каждом кадре: до 1200 новых `ShipInSpace` + `Coordinates` +
        // `Velocity` + `Pair`. При 60 FPS это ~300 000 объектов в секунду.
        //
        // Теперь результат кэшируется по `(позиция, цель, курс, карта)` —
        // путь пересчитывается только когда корабль реально сдвинулся.
        val autopilotPath: List<Pair<Float, Float>> = run {
            val ship = session.playerShip()
            val target = combatWaypoint ?: ship?.targetCoordinates
            if (ship == null || target == null) {
                emptyList()
            } else {
                val key = AutopilotPreview.cacheKey(
                    start = ship.coordinates,
                    target = target,
                    courseDeg = ship.heading.toFloat(),
                    mapId = systemMap.id,
                )
                if (cachedPathKey != key) {
                    cachedPath = AutopilotPreview.simulate(ship, target, systemMap)
                    cachedPathKey = key
                }
                cachedPath
            }
        }

        // Слой 1: Canvas — фигуры
        Canvas(
            Modifier
                .fillMaxSize()
                // КЛЮЧИ ВАЖНЫ: с `Unit` замыкание захватывает `activeTool = NONE`
                // при первом кадре и больше не обновляется — режимы не работали,
                // ЛКМ всегда ставила waypoint. Перезапуск при смене режима/выбора
                // гарантирует, что обработчик видит актуальные значения.
                .pointerInput(activeTool, selectedWeaponSlots, weaponPanelOpen) {
                    awaitPointerEventScope {
                        // TD-74 Шов 2: логика жестов вынесена в MapInputController.
                        // Здесь только получение события и применение эффекта.
                        val input = org.oncraft.ui.desktop.systemmap.MapInputController()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            val pos = change.position

                            when (event.type) {
                                androidx.compose.ui.input.pointer.PointerEventType.Press -> {
                                    if (event.buttons.isSecondaryPressed) {
                                        val isPlanning = session.worldPhase == org.oncraft.session.api.WorldPhase.PLANNING
                                        when (val eff = input.onSecondaryPress(pos, isPlanning)) {
                                            is org.oncraft.ui.desktop.systemmap.InputEffect.OpenMenu -> {
                                                rmbMenuPos = eff.pos
                                                rmbMenuVisible = true
                                                rmbMenuSeq++
                                            }
                                            else -> Unit
                                        }
                                    }
                                    if (event.buttons.isPrimaryPressed) {
                                        input.onPrimaryPress(pos, System.currentTimeMillis())
                                    }
                                }

                                androidx.compose.ui.input.pointer.PointerEventType.Move -> {
                                    when (val eff = input.onMove(pos)) {
                                        is org.oncraft.ui.desktop.systemmap.InputEffect.Pan -> {
                                            cameraState.panBy(eff.delta.x, eff.delta.y, scaleUpdated, playerInterpUpdated)
                                        }
                                        is org.oncraft.ui.desktop.systemmap.InputEffect.CloseMenu -> {
                                            rmbMenuVisible = false
                                            rmbMenuItems = emptyList()
                                        }
                                        else -> Unit
                                    }

                                    // TD-65 §2.5: hover-детект для тултипа.
                                    val hovered = resolveHoverTarget(
                                        session = session,
                                        screenPos = pos,
                                        celestials = celestials,
                                        cameraState = cameraState,
                                        widthPx = widthPxUpdated,
                                        heightPx = heightPxUpdated,
                                        systemMap = systemMap,
                                        playerInterp = playerInterpUpdated,
                                        tick = tick,
                                    )
                                    if (hovered?.first != hoveredTooltipId) {
                                        hoveredTooltipId = hovered?.first
                                        hoveredTooltipText = hovered?.second
                                        hoveredTooltipScreenPos = pos
                                    } else if (hovered != null) {
                                        hoveredTooltipText = hovered.second
                                        hoveredTooltipScreenPos = pos
                                    }
                                }

                                androidx.compose.ui.input.pointer.PointerEventType.Release -> {
                                    if (!event.buttons.isSecondaryPressed) {
                                        input.onSecondaryRelease()
                                    }
                                    if (input.isPrimaryDown && !event.buttons.isPrimaryPressed) {
                                        val world = screenToWorldCoords(cameraState, systemMap, pos, widthPxUpdated, heightPxUpdated, playerInterpUpdated)
                                        val celestialHit = resolveCelestialHit(pos.x, pos.y, celestials)
                                        // SR2-модель: клик по кораблю. Владелец описал наведение
                                        // так: выбрал гекс оружия — кликнул по врагу. Резолвим
                                        // корабль под курсором и передаём его наверх
                                        // отдельным колбэком, не меняя CelestialHit.
                                        val shipHitId = resolveShipHit(
                                            pos = pos,
                                            session = session,
                                            camera = cameraState,
                                            map = systemMap,
                                            widthPx = widthPxUpdated,
                                            heightPx = heightPxUpdated,
                                            playerInterp = playerInterpUpdated,
                                            renderState = renderState,
                                        )
                                        // Наведение важнее waypoint: если панель открыта и
                                        // клик попал по врагу — ставим цель, waypoint НЕ ставим.
                                        // Режим владеет кликом целиком: когда инструмент не NONE,
                                        // waypoint не ставится никогда (2026-10-21).
                                        when (activeTool) {
                                            org.oncraft.ui.desktop.world.MapTool.WEAPON -> {
                                                if (shipHitId != null && selectedWeaponSlots.isNotEmpty()) {
                                                    onAssignWeaponTargets(selectedWeaponSlots.toList(), shipHitId)
                                                }
                                                onPrimaryHandled()
                                            }
                                            org.oncraft.ui.desktop.world.MapTool.SCAN -> {
                                                if (shipHitId != null) onScanShip(shipHitId)
                                                else onToolCancelled()
                                                onPrimaryHandled()
                                            }
                                            org.oncraft.ui.desktop.world.MapTool.NONE ->
                                                when (val eff = input.onPrimaryRelease(pos, System.currentTimeMillis(), world, celestialHit)) {
                                                    is org.oncraft.ui.desktop.systemmap.InputEffect.Click ->
                                                        onWorldClick(eff.world, eff.celestial)
                                                    is org.oncraft.ui.desktop.systemmap.InputEffect.DoubleClick ->
                                                        onWorldDoubleClick(eff.world, eff.celestial)
                                                    else -> Unit
                                                }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    val delta = event.changes.first().scrollDelta.y
                    cameraState.applyZoom(delta)
                }
        ) {
            val pointScale = cameraState.pointScale()

            // Фон галактики — вынесен в SystemMapStaticLayers (TD-74 Шов 2).
            val galaxyBitmap = AssetResolver.resolveByConvention("galaxy", "backgrounds/%s.jpg")
            if (galaxyBitmap != null) {
                drawGalaxyBackground(galaxyBitmap, systemMap, cameraState, playerInterpUpdated)
            }

            // Звезда в центре — вынесена в SystemMapStaticLayers.
            val starPos = toScreen(cameraState, systemMap, systemMap.width / 2, systemMap.height / 2, widthPx, heightPx, playerInterpUpdated)
            drawStar(
                systemMap = systemMap,
                assetRegistry = assetRegistry,
                cameraState = cameraState,
                starPos = starPos,
                widthPx = widthPx,
                heightPx = heightPx,
                playerInterp = playerInterpUpdated,
                pointScale = pointScale,
            )

            // Jump points и станции — вынесены в SystemMapStaticLayers.
            drawJumpPoints(
                systemMap = systemMap,
                cameraState = cameraState,
                widthPx = widthPx,
                heightPx = heightPx,
                playerInterp = playerInterpUpdated,
                pointScale = pointScale,
            )

            drawStations(
                systemMap = systemMap,
                cameraState = cameraState,
                renderState = renderState,
                tick = tick,
                widthPx = widthPx,
                heightPx = heightPx,
                playerInterp = playerInterpUpdated,
                pointScale = pointScale,
            )

            // Планеты — спрайт по assetRegistry (fallback — голубой круг)
            celestials.clear()
            // TD-67: станции в хит-модели. drawStations рисует их выше (в DrawScope),
            // здесь повторно вычисляем экранную позицию для hit-test.
            systemMap.stations.forEach { st ->
                val stPos = celestialPos(cameraState, renderState, systemMap, "st:${st.stationId}", st.positionAtFloat(tick), widthPx, heightPx, playerInterpUpdated)
                celestials += CelestialScreenInfo(
                    hit = CelestialHit.Station(st.stationId),
                    screenX = stPos.x,
                    screenY = stPos.y,
                    // Совпадает с визуальным квадратом 20f * pointScale в drawStations.
                    screenRadius = 10f * pointScale,
                )
            }
            systemMap.planets.forEach { p ->
                val pos = celestialPos(cameraState, renderState, systemMap, p.id, p.positionAtFloat(tick), widthPx, heightPx, playerInterpUpdated)
                val planetRadius = p.radius.toFloat() * 0.52f * pointScale
                celestials += CelestialScreenInfo(
                    hit = CelestialHit.Planet(p.id),
                    screenX = pos.x,
                    screenY = pos.y,
                    screenRadius = planetRadius,
                )
                val sprite = AssetResolver.resolve(
                    registry = assetRegistry,
                    ref = p.image,
                    "planet:${p.type.name}",
                    "planet",
                    "celestial",
                )
                // c.6.3: мягкий ореол планеты (уменьшенный).
                val glowColor = when (p.type) {
                    org.oncraft.space.model.PlanetType.HABITABLE -> Color(0xFF64B5F6)
                    org.oncraft.space.model.PlanetType.DESERT -> Color(0xFFE57373)
                    org.oncraft.space.model.PlanetType.LAVA -> Color(0xFFFF7043)
                    org.oncraft.space.model.PlanetType.ICE -> Color(0xFFB3E5FC)
                    org.oncraft.space.model.PlanetType.OCEAN -> Color(0xFF4FC3F7)
                    org.oncraft.space.model.PlanetType.ROCKY -> Color(0xFFBCAAA4)
                    org.oncraft.space.model.PlanetType.GAS_GIANT -> Color(0xFFCE93D8)
                    org.oncraft.space.model.PlanetType.MOON -> Color(0xFF9E9E9E)
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to glowColor.copy(alpha = 0.30f),
                        0.45f to glowColor.copy(alpha = 0.12f),
                        1f to Color.Transparent,
                        center = pos,
                        radius = planetRadius * 1.30f
                    ),
                    radius = planetRadius * 1.30f,
                    center = pos
                )
                if (sprite != null) {
                    drawSpriteAt(sprite, pos.x, pos.y, planetRadius * 2f)
                } else {
                    drawCircle(Color(0xFF4FC3F7), radius = planetRadius, center = pos)
                }

                // Облака поверх планеты, медленное вращение. Только для HABITABLE.
                val cloudsBitmap = AssetResolver.resolve(
                    registry = assetRegistry,
                    ref = null,
                    "planet:clouds",
                    "planet_clouds",
                )
                if (cloudsBitmap != null && p.type == org.oncraft.space.model.PlanetType.HABITABLE) {
                    val planetSize = (planetRadius * 2f).toInt()
                    // Угол вращения: 0.1 градуса за tick = 3°/сек = 120 сек/оборот.
                    val angle = (tick * 0.1f) % 360f
                    clipPath(
                        path = Path().apply {
                            addOval(Rect(center = pos, radius = planetRadius))
                        }
                    ) {
                        rotate(angle, pivot = pos) {
                            drawImage(
                                image = cloudsBitmap,
                                dstOffset = IntOffset(
                                    (pos.x - planetRadius).toInt(),
                                    (pos.y - planetRadius).toInt()
                                ),
                                dstSize = IntSize(planetSize, planetSize)
                            )
                        }
                    }
                }

                // Луны — спрайт по assetRegistry (fallback — серый кружок)
                p.moons.forEach { m ->
                    val mpos = celestialPos(cameraState, renderState, systemMap, "moon:${m.id}", p.positionOfMoonFloat(m, tick), widthPx, heightPx, playerInterpUpdated)
                    val moonRadius = m.radius.toFloat() * 1.2f * pointScale
                    celestials += CelestialScreenInfo(
                        hit = CelestialHit.Moon(m.id, p.id),
                        screenX = mpos.x,
                        screenY = mpos.y,
                        screenRadius = moonRadius,
                    )
                    val moonSprite = AssetResolver.resolve(
                        registry = assetRegistry,
                        ref = m.image,
                        "moon",
                        "celestial",
                    )
                    // c.6.3: мягкий ореол луны.
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color(0xFFCFD8DC).copy(alpha = 0.20f),
                            0.5f to Color(0xFFCFD8DC).copy(alpha = 0.06f),
                            1f to Color.Transparent,
                            center = mpos,
                            radius = moonRadius * 1.4f
                        ),
                        radius = moonRadius * 1.4f,
                        center = mpos
                    )
                    if (moonSprite != null) {
                        drawSpriteAt(moonSprite, mpos.x, mpos.y, moonRadius * 2f)
                    } else {
                        drawCircle(Color(0xFF78909C), radius = moonRadius, center = mpos)
                    }
                }
            }

            // TD-65 §2: синхронизируем список для построения RMB-меню.
            // Построение меню — разовое при открытии, но список должен быть свежим.
            celestialsForMenu = celestials.toList()

            // ACTIVITY Фаза 6: маркер цели квеста.
            //
            // Рисуется после небесных тел, чтобы быть поверх них:
            // подсказка должна бросаться в глаза, а не тонуть в спрайте
            // планеты. Фаза пульса берётся от `tick`, а не от wall-clock —
            // в тестах и реплее картинка остаётся детерминированной.
            questMarker?.let { marker ->
                val targetPos: Offset? = if (marker.isSystemLevel) {
                    null
                } else {
                    celestials.firstOrNull { it.hit.toString().contains(marker.targetId!!) }
                        ?.let { Offset(it.screenX, it.screenY) }
                }

                if (targetPos != null) {
                    val pulse = 0.5f + 0.5f * kotlin.math.sin(session.state.tick.toFloat() * 0.08f)
                    drawCircle(
                        color = Color(0xFFFFD54F).copy(alpha = 0.25f + 0.35f * pulse),
                        radius = 18f * pointScale + 6f * pulse,
                        center = targetPos,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * pointScale),
                    )
                    drawCircle(
                        color = Color(0xFFFFD54F),
                        radius = 3f * pointScale,
                        center = targetPos,
                    )
                }
            }

            // Покачивание невесомости: фаза от тика симуляции, а не от
            // wall-clock — в тестах и реплее картинка остаётся детерминированной.
            //
            // 0.018 вместо 0.18: при прежнем шаге за один ход (сотни тиков)
            // корабль успевал качнуться три раза и читался как болванчик.
            // 0.027 вместо 0.018 (+50% к скорости) и амплитуда 3px вместо 2px:
            // владелец попросил заметнее. Шаг 0.18 был «болванчиком»
            // (три колебания за ход), так что потолок не превышен.
            val bobPhase = session.state.tick.toFloat() * 0.027f
            val pathBobX = kotlin.math.sin(bobPhase) * 3f * pointScale

            // Линия автопилота.
            //
            // Раньше она рисовалась только при `combatWaypoint != null`, то есть
            // **только в бою**. В обычном полёте «ПКМ → Лететь» корабль ехал,
            // а линии не было — игрок не видел, куда летит и докуда.
            // Теперь источник — цель самого корабля: если она есть, рисуем.
            val autopilotTarget: Coordinates? = combatWaypoint
                ?: session.playerShip()?.targetCoordinates

            // Combat waypoint preview (c.2.12): линия до флага + точка каждые N тиков.
            if (autopilotTarget != null) {
                val playerShip = session.playerShip()
                if (playerShip != null) {
                    // N = resolutionTicksTotal из CombatState (не хардкод).
                    val ticksPerTurn = (session as? org.oncraft.app.system.SystemSession)
                        ?.combatState?.resolutionTicksTotal ?: 90

                    // Симуляция автопилота: путь от корабля до флага.
                    // Вынесено в `AutopilotPreview` и кэшируется: раньше цикл на 1200
                    // шагов шёл прямо в `Canvas` — на КАЖДОМ кадре до 1200 `ShipInSpace`.
                    val simPoints = autopilotPath

                    // Начало пути — визуальный центр корабля: спрайт смещён
                    // качкой, и без этого линия выходит из «пустоты» рядом.
                    val shipScr = cameraState.worldToScreenFloat(
                        simPoints[0].first, simPoints[0].second,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    ).let { androidx.compose.ui.geometry.Offset(it.x + pathBobX, it.y) }
                    val flagScr = cameraState.worldToScreenFloat(
                        autopilotTarget.x.toFloat(), autopilotTarget.y.toFloat(),
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )

                    // Линия — этот ход зелёный, дальше красный.
                    val thisTurnColor = Color(0xFF66BB6A)
                    val farTurnColor = Color(0xFFEF5350)

                    // Точки каждые ticksPerTurn — определим границы цветов.
                    val safePath = Path().apply { moveTo(shipScr.x, shipScr.y) }
                    val farPath = Path()
                    var farStarted = false
                    for (i in 1 until simPoints.size) {
                        val p = cameraState.worldToScreenFloat(
                            simPoints[i].first, simPoints[i].second,
                            widthPx, heightPx, systemMap.width, systemMap.height,
                            playerInterpUpdated
                        )
                        if (i <= ticksPerTurn) {
                            safePath.lineTo(p.x, p.y)
                        } else {
                            if (!farStarted) {
                                val prev = cameraState.worldToScreenFloat(
                                    simPoints[ticksPerTurn].first, simPoints[ticksPerTurn].second,
                                    widthPx, heightPx, systemMap.width, systemMap.height,
                                    playerInterpUpdated
                                )
                                farPath.moveTo(prev.x, prev.y)
                                farStarted = true
                            }
                            farPath.lineTo(p.x, p.y)
                        }
                    }
                    drawPath(safePath, thisTurnColor, style = Stroke(width = 1.5f))
                    if (farStarted) {
                        drawPath(farPath, farTurnColor, style = Stroke(width = 1.5f))
                    }

                    // Точка каждые ticksPerTurn.
                    var t = ticksPerTurn
                    while (t < simPoints.size) {
                        val p = cameraState.worldToScreenFloat(
                            simPoints[t].first, simPoints[t].second,
                            widthPx, heightPx, systemMap.width, systemMap.height,
                            playerInterpUpdated
                        )
                        drawCircle(
                            color = if (t <= ticksPerTurn) thisTurnColor else farTurnColor,
                            radius = 4f,
                            center = p,
                            style = Stroke(width = 1.5f)
                        )
                        t += ticksPerTurn
                    }

                    // Флаг.
                    drawCircle(
                        color = thisTurnColor,
                        radius = 6f,
                        center = flagScr,
                        style = Stroke(width = 2f)
                    )
                }
            }

            // Корабли — жёлтые/цветные точки
            // Кэш уровней детализации на текущий кадр: даёт гистерезис.
            val spriteRadiusPx = 11f * pointScale / 2f
            val lodCache = HashMap<String, org.oncraft.ui.desktop.render.ShipLod>()
            val stats = org.oncraft.ui.desktop.render.RenderStats()
            stats.frameMillis = frameMillisState.floatValue
            stats.totalShips = rawShips.size

            // Кто участвует в текущем бою — тем полная детализация даже вдали.
            // Игрок должен видеть, кто по нему стреляет, а не точку.
            val combatEnemyIds: Set<String> = run {
                val cs = (session as? org.oncraft.app.system.SystemSession)?.combatState
                cs?.plans?.keys?.filter { it != playerShipId }?.toSet() ?: emptySet()
            }

            rawShips.forEach { s ->
                val curPos = RenderState.shipFloatPosition(s)
                val interp = renderState.interpolateShipFloat(
                    s.shipId,
                    curPos
                )
                val pos = cameraState.worldToScreenFloat(
                    interp.first, interp.second,
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                val isPlayer = s.shipId == playerShipId

                // Куллинг с учётом зума и радиуса объекта.
                if (!org.oncraft.ui.desktop.render.isVisibleOnScreen(
                        pos.x, pos.y, widthPx, heightPx,
                        radiusPx = spriteRadiusPx,
                        zoom = camZoomNow,
                    )
                ) {
                    stats.culledShips++
                    return@forEach
                }

                // Уровень детализации с гистерезисом: предыдущий уровень гасит
                // мерцание на границе (см. LodConfig).
                val lod = org.oncraft.ui.desktop.render.lodFor(
                    pos.x, pos.y, widthPx, heightPx,
                    playerShipId = playerShipId ?: "",
                    shipId = s.shipId,
                    previous = lodCache[s.shipId],
                ).let { raw ->
                    // Семантический LOD: участник текущего боя рисуется полностью
                    // даже вдали. Игрок должен видеть, кто стреляет.
                    val inCombat = combatEnemyIds.contains(s.shipId)
                    if (inCombat && !isPlayer) org.oncraft.ui.desktop.render.ShipLod.FULL else raw
                }
                lodCache[s.shipId] = lod
                stats.drawnShips++
                stats.countLod(lod)

                // Самый дальний уровень: точки хватает, силуэт уже не различим.
                if (lod == org.oncraft.ui.desktop.render.ShipLod.DOT && !isPlayer) {
                    drawCircle(
                        color = shipColor(s, playerShipId),
                        radius = 1.5f * pointScale,
                        center = pos,
                    )
                    return@forEach
                }

            // TD-20.1: подсветка цели
            if (s.shipId == combatTarget) {
                drawCircle(
                    color = Color(0xFFFF5252),
                    radius = 14f * pointScale,
                    center = pos,
                    style = Stroke(width = 2f)
                )
            }

            // SR2-модель: метки оружия над целью.
            // `distinctBy(slotIndex)` — защита от дублей: если `weaponsFor`
            // вернёт один слот дважды (бывает после пересборки сетки), бейджи
            // визуально начинают копиться на враге (баг владельца).
            val markedWeapons = weaponChips
                .filter { it.targetId == s.shipId && it.usable }
                .distinctBy { it.slotIndex }
            if (markedWeapons.isNotEmpty()) {
                val shipDist = run {
                    val px = session.playerShip()?.positionFloat
                    if (px == null) 0f else {
                        val dx = px.first - s.positionFloat.first
                        val dy = px.second - s.positionFloat.second
                        kotlin.math.sqrt(dx * dx + dy * dy)
                    }
                }
                var badgeX = pos.x + 12f
                markedWeapons.forEach { w ->
                    val inRange = shipDist <= w.range.toFloat()
                    val badgeColor = if (inRange) Color(0xFF38BDF8) else Color(0xFF64748B)
                    drawRoundRect(
                        color = Color(0xCC111C33),
                        topLeft = androidx.compose.ui.geometry.Offset(badgeX, pos.y - 26f),
                        size = androidx.compose.ui.geometry.Size(30f, 13f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
                    )
                    drawRoundRect(
                        color = badgeColor,
                        topLeft = androidx.compose.ui.geometry.Offset(badgeX, pos.y - 26f),
                        size = androidx.compose.ui.geometry.Size(30f, 13f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
                        style = Stroke(width = 1.5f),
                    )
                    // drawText берёт доступную ширину от края канваса и падает
                    // с `maxWidth(-1)`, если бейдж у правого/нижнего края.
                    // Передаём явные ограничения — рендер становится безопасным.
                    val measured = textMeasurerForBadges.measure(
                        text = w.label,
                        style = androidx.compose.ui.text.TextStyle(
                            color = if (inRange) Color(0xFFE2E8F0) else Color(0xFF94A3B8),
                            fontSize = 9.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        ),
                        constraints = androidx.compose.ui.unit.Constraints(
                            maxWidth = 40, maxHeight = 30,
                        ),
                    )
                    drawText(
                        textLayoutResult = measured,
                        topLeft = androidx.compose.ui.geometry.Offset(badgeX + 3f, pos.y - 25f),
                    )
                    badgeX += 33f
                }
            }

            // Сдвиг качки тот же, что у спрайта: иначе огонь вылетает
            // из пустоты рядом с кораблём.
            val shipBobX = pathBobX

            // c.4.1 / TD-109c: луч выстрела. У каждого выстрела своё время
            // воспроизведения (`delayTicks`), поэтому залп идёт очередью,
            // а не одним кадром.
            if (combatShots.isNotEmpty() && volleyElapsedTicks < Float.MAX_VALUE) {
                combatShots.filter { it.shooterId == s.shipId }.forEach { shot ->
                    // Ещё не время — выстрел просто не рисуется.
                    val localTicks = volleyElapsedTicks - shot.delayTicks
                    if (localTicks < 0f || localTicks >= SHOT_ANIM_TICKS) return@forEach

                    // TD-109c fix: старт луча — ТЕКУЩАЯ позиция корабля, а не
                    // `shot.fromX/fromY`. В шоте — снимок момента выстрела, и если
                    // корабль сместился за время очереди, луч вылетал из старой точки
                    // (баг «спрайт идёт от старого места»).
                    // Цель (`shot.toX/toY`) ОСТАВЛЯЕМ из шота: стреляли туда, где
                    // цель была в момент выстрела.
                    val fromScr = cameraState.worldToScreenFloat(
                        s.positionFloat.first, s.positionFloat.second,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )
                    val toScr = cameraState.worldToScreenFloat(
                        shot.toX, shot.toY,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )

                    // Луч вылетает из носа корабля, а не из центра точки:
                    // сдвигаем старт вперёд по курсу на половину спрайта и
                    // добавляем качку — иначе при качании огонь «отрывается».
                    val muzzleLen = 7f * pointScale
                    val muzzleX = fromScr.x + kotlin.math.cos(s.heading.toFloat()) * muzzleLen + shipBobX
                    val muzzleY = fromScr.y + kotlin.math.sin(s.heading.toFloat()) * muzzleLen
                    val startScr = androidx.compose.ui.geometry.Offset(muzzleX, muzzleY)

                    val p = (localTicks / SHOT_ANIM_TICKS).coerceIn(0f, 1f)
                    // progress 0..0.5: луч растёт, alpha=1.
                    // progress 0.5..1: луч затухает, alpha падает.
                    val growP = (p * 2f).coerceAtMost(1f)
                    val fadeP = ((p - 0.5f) * 2f).coerceAtLeast(0f)
                    val alpha = (1f - fadeP).coerceIn(0f, 1f)

                    val endX = startScr.x + (toScr.x - startScr.x) * growP
                    val endY = startScr.y + (toScr.y - startScr.y) * growP

                    // Луч рисуется спрайтом (Kenney) с BlendMode.Plus:
                    // чёрный фон картинки не добавляет света и становится
                    // прозрачным, а сам луч светится поверх звёзд.
                    // Если ассет не найден — drawLaser рисует обычную линию.
                    drawLaser(
                        from = startScr,
                        to = androidx.compose.ui.geometry.Offset(endX, endY),
                        sprite = laserSprite,
                        thickness = 8f * pointScale.coerceIn(0.6f, 2f),
                        alpha = alpha,
                    )
                }
            }

                if (isPlayer) {
                    val sprite = resolveShipSprite(s, assetRegistry, moduleRegistry, hullRegistry)
                        ?: AssetResolver.resolve(assetRegistry, null, "ship:player", "ship", "npc")
                    // c.2.8: при посадке ship сжимается, при take-off растёт из 0.
                    // c.2.9: только прозрачность, без shrink.
                    val shipSize = 11f * pointScale * hullSizeMul(hullTierOf(s, hullRegistry))
                    // TD-22-engine-visual: плавное появление/затухание.
                    val targetFlame = (s.velocity.magnitude / 1.5).toFloat().coerceIn(0f, 1f)
                    val prevFlame = flameAlphaCache[s.shipId] ?: 0f
                    val newFlame = prevFlame + (targetFlame - prevFlame) * 0.06f
                    flameAlphaCache[s.shipId] = newFlame
                    drawEngineFlames(s, pos, pointScale, newFlame, bobX = shipBobX)
                    if (sprite != null) {
                        val headingDegrees = renderState.headingDegreesFor(
                            s.shipId,
                            s.heading
                        )
                        val alpha = when {
                            landingActive -> org.oncraft.combat.model.ShipPhaseAlpha.landing(landingProgress)
                            takeoffActive -> org.oncraft.combat.model.ShipPhaseAlpha.takeoff(takeoffProgress)
                            else -> 1f
                        }
                        // c.2.9 fix: сохраняем пропорции спрайта (98x75), не растягиваем в квадрат.
                        val aspect = sprite.width.toFloat() / sprite.height.toFloat()
                        val drawW = if (aspect >= 1f) shipSize else shipSize * aspect
                        val drawH = if (aspect >= 1f) shipSize / aspect else shipSize
                        // Псевдо-3D: крен по скорости изменения курса.
                        // Спрайт нарисован «носом вверх», поэтому крен
                        // добавляется к heading, а не заменяет его.
                        val bank = renderState.bankDegrees(s.shipId, headingDegrees)
                        // Покачивание невесомости: ±2px **по горизонтали**.
                        // Вертикальное покачивание читается как «корабль клюёт
                        // носом» и путается с тангажом; боковое — как качка.
                        //
                        // Смещение в экранных координатах, а не в локальных:
                        // рисовать его надо ДО rotate, иначе поворот
                        // развернёт и сам сдвиг.
                        val bob = shipBobX
                        // Дробное смещение — через translate, а не в dstOffset:
                        // dstOffset принимает IntOffset и округляет, из-за чего
                        // плавная качка читается как прыжки по пикселям.
                        translate(bob, 0f) {
                            // Тень и контровой свет рисуются ВНУТРИ поворота:
                            // они построены из самого спрайта, значит должны
                            // повторять его ориентацию. Снаружи тень от
                            // повёрнутого корабля «лежала бы боком».
                            if (lod == org.oncraft.ui.desktop.render.ShipLod.FULL) {
                                val size = androidx.compose.ui.geometry.Size(drawW, drawH)
                                val rect = Offset(pos.x - drawW / 2f, pos.y - drawH / 2f)

                                // Тень и контровой свет — целым спрайтом: они
                                // строятся из силуэта и не должны разваливаться
                                // на половинки (иначе на стыке виден шов).
                                rotate(degrees = headingDegrees + bank, pivot = pos) {
                                    drawShipShadow(sprite, rect, size)
                                    drawShipRimLight(sprite, rect, size, Color(0xFF3FD8FF))
                                }

                                // Сам корпус — с эффектом крена: уходящая
                                // половина сжимается и темнеет (псевдо-3D).
                                drawShipSplitSquash(
                                    image = sprite,
                                    center = pos,
                                    dstSize = size,
                                    bankDegrees = bank,
                                    headingDegrees = headingDegrees + bank,
                                    alpha = alpha,
                                    // Растяжение вдоль курса от тяги: 0 — покой,
                                    // 1 — полный газ. Тяга уже сглажена в newFlame.
                                    elongation =
                                        org.oncraft.ui.desktop.render.elongationForSpeed(
                                            speed = newFlame,
                                            maxSpeed = 1f,
                                        ),
                                    // Тангаж — «клюёт носом» на резком развороте.
                                    // Порог высокий: на штатном вираже — ноль.
                                    pitchDegrees = renderState.pitchDegrees(
                                        s.shipId,
                                        headingDegrees,
                                    ),
                                )

                                // Струя — тоже вне поворота: сопла смотрят
                                // по курсу, а не по крену.
                                val d = exhaustDirection(s.heading)
                                drawEngineMuzzleCone(
                                    origin = Offset(
                                        pos.x + d.first * drawW * 0.40f,
                                        pos.y + d.second * drawH * 0.40f,
                                    ),
                                    dirX = d.first,
                                    dirY = d.second,
                                    intensity = newFlame,
                                    color = Color(0xFFFFA726),
                                    scale = pointScale,
                                )
                            } else {
                                rotate(degrees = headingDegrees + bank, pivot = pos) {
                                    drawImage(
                                        image = sprite,
                                        dstOffset = IntOffset(
                                            (pos.x - drawW / 2f).toInt(),
                                            (pos.y - drawH / 2f).toInt()
                                        ),
                                        dstSize = IntSize(drawW.toInt(), drawH.toInt()),
                                        alpha = alpha
                                    )
                                }
                            }
                        }
                    } else {
                        val radius = 9f * pointScale
                        drawCircle(color = Color(0xFFFFEB3B), radius = radius, center = pos)
                        drawCircle(
                            color = Color(0xFF000000),
                            radius = radius + 2f,
                            center = pos,
                            style = Stroke(2f)
                        )
                    }
                } else {
                    // TD-79b-anim: NPC растворяется при Landing / проявляется при Takeoff.
                    val npcAlpha = npcAlphaFor(s.shipId)
                    if (npcAlpha > 0.01f) {
                        val npcBob = kotlin.math.sin(bobPhase + 1.7f) * 3f * pointScale
                        val npcSprite = resolveShipSprite(s, assetRegistry, moduleRegistry, hullRegistry)
                        if (npcSprite != null) {
                            val headingDegrees = renderState.headingDegreesFor(s.shipId, s.heading)
                            val npcSize = 10f * pointScale * hullSizeMul(hullTierOf(s, hullRegistry))
                            val aspect = npcSprite.width.toFloat() / npcSprite.height.toFloat()
                            val dw = if (aspect >= 1f) npcSize else npcSize * aspect
                            val dh = if (aspect >= 1f) npcSize / aspect else npcSize
                            val npcBank = renderState.bankDegrees(s.shipId, headingDegrees)
                            val npcBobInner = npcBob
                            translate(npcBobInner, 0f) {
                                rotate(degrees = headingDegrees + npcBank, pivot = pos) {
                                    drawImage(
                                        image = npcSprite,
                                        dstOffset = IntOffset((pos.x - dw / 2f).toInt(), (pos.y - dh / 2f).toInt()),
                                        dstSize = IntSize(dw.toInt(), dh.toInt()),
                                        alpha = npcAlpha,
                                    )
                                }
                            }
                        } else {
                            val color = shipColor(s, playerShipId)
                            val radius = 5f * pointScale
                            drawCircle(color = color.copy(alpha = npcAlpha), radius = radius, center = pos)
                        }
                        val targetFlameNpc = (s.velocity.magnitude / 1.5).toFloat().coerceIn(0f, 1f)
                        val prevFlameNpc = flameAlphaCache[s.shipId] ?: 0f
                        val newFlameNpc = prevFlameNpc + (targetFlameNpc - prevFlameNpc) * 0.06f
                        flameAlphaCache[s.shipId] = newFlameNpc
                        drawEngineFlames(s, pos, pointScale, newFlameNpc, bobX = npcBob)
                    }
                }
            }

            // Разлёт оторванных деталей.
            //
            // Рисуем после кораблей: обломок должен быть поверх корпуса,
            // а не под ним. Направление берётся из `debrisAt` — оно
            // детерминировано (tick, shipId, slotIndex), поэтому у хоста,
            // гостя и в реплее полёт совпадает.
            if (debris.isNotEmpty()) {
                debris.forEach { flight ->
                    val flyer = org.oncraft.ui.desktop.theme.debrisAt(
                        destroyedAt = flight.destroyedAt,
                        nowTick = session.state.tick,
                        shipId = flight.shipId,
                        slotIndex = flight.slotIndex,
                    ) ?: return@forEach

                    // Место отрыва — корабль. Если его уже нет (уничтожен
                    // в том же тике), обломок не рисуется: летящий мусор
                    // из ниоткуда хуже, чем его отсутствие.
                    val ship = session.state.findShip(flight.shipId) ?: return@forEach
                    val pos = cameraState.worldToScreenFloat(
                        ship.positionFloat.first,
                        ship.positionFloat.second,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated,
                    )

                    val drift = 26f * pointScale
                    val dx = pos.x + flyer.dx * drift
                    val dy = pos.y + flyer.dy * drift

                    // Осколок — маленький тускнеющий ромб.
                    drawCircle(
                        color = Color(0xFFFF8A65).copy(alpha = flyer.alpha * 0.8f),
                        radius = 2.5f * pointScale * (0.4f + flyer.alpha),
                        center = Offset(dx, dy),
                    )
                }
            }

            // TD-22c: лут — пульсирующий золотой/коричневый кружок + спрайт
            rawLoot.forEach { loot ->
                val pos = cameraState.worldToScreenFloat(
                    loot.x, loot.y,
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                val pulse = 1f + 0.2f * kotlin.math.sin(session.state.tick * 0.15f)
                // Внешнее кольцо — золотое
                drawCircle(
                    color = Color(0xFFFFD54F).copy(alpha = 0.6f),
                    radius = 10f * pointScale * pulse,
                    center = pos,
                    style = Stroke(width = 1.5f)
                )
                // Ядро — коричневый crate
                drawCircle(
                    color = Color(0xFF8D6E63),
                    radius = 6f * pointScale * pulse,
                    center = pos
                )
                // Спрайт debris
                val debrisSprite = AssetLoader.load("loot/debris")
                if (debrisSprite != null) {
                    val spriteSize = 14f * pointScale * pulse
                    drawImage(
                        image = debrisSprite,
                        dstOffset = IntOffset(
                            (pos.x - spriteSize / 2f).toInt(),
                            (pos.y - spriteSize / 2f).toInt()
                        ),
                        dstSize = IntSize(
                            spriteSize.toInt(), spriteSize.toInt()
                        )
                    )
                }
            }

            // c.4.3: вспышка попадания в точке цели.
            if (combatTarget != null && hitFlashProgress < 1f) {
                val targetShip = session.state.findShip(combatTarget)
                if (targetShip != null) {
                    val tp = cameraState.worldToScreenFloat(
                        targetShip.positionFloat.first,
                        targetShip.positionFloat.second,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )
                    val p = hitFlashProgress
                    val r = 8f + p * 24f
                    val alpha = (1f - p).coerceIn(0f, 1f)
                    // Цвет: синий если щит ещё жив, красный если hull.
                    val ringColor = if (targetShip.ship.shieldHp > 0)
                        Color(0xFF42A5F5).copy(alpha = alpha)
                    else
                        Color(0xFFFF5252).copy(alpha = alpha)
                    drawCircle(
                        color = ringColor,
                        radius = r,
                        center = tp,
                        style = Stroke(width = 2.5f)
                    )
                    // Доп. внутреннее кольцо — «удар».
                    drawCircle(
                        color = ringColor.copy(alpha = alpha * 0.6f),
                        radius = r * 0.6f,
                        center = tp,
                        style = Stroke(width = 1f)
                    )
                }
            }

            // Взрывы: спрайт-лист boom.png. Кадр берётся от тика, поэтому
            // анимация детерминирована. Если лист не загрузился,
            // drawExplosion сам нарисует расширяющееся кольцо.
            val nowTick = tickCounterNow.toLong()
            explosions.forEach { ex ->
                val ep = cameraState.worldToScreenFloat(
                    ex.x, ex.y,
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                drawExplosion(
                    explosion = ex.copy(x = ep.x, y = ep.y),
                    tick = nowTick,
                    sheet = explosionSheet,
                )
            }

            // Отладочный оверлей (F3): показывает, что реально отсеклось.
            // Без него «стало быстрее» и «ничего не изменилось» неотличимы.
            if (debugOverlay) {
                drawRenderStatsOverlay(stats)
            }

        }

        // Слой 3: Подписи — Text overlay
        systemMap.planets.forEach { p ->
            val pos = celestialPos(cameraState, renderState, systemMap, p.id, p.positionAtFloat(tick), widthPx, heightPx, playerInterpUpdated)
            Text(
                text = p.id,
                color = Color(0xFFB0C4DE),
                fontSize = 11.sp,
                modifier = Modifier.offset(
                    x = with(density) { pos.x.toDp() } + 14.dp,
                    y = with(density) { pos.y.toDp() } - 6.dp
                )
            )
        }
        systemMap.stations.forEach { st ->
            val pos = celestialPos(cameraState, renderState, systemMap, "st:${st.stationId}", st.positionAtFloat(tick), widthPx, heightPx, playerInterpUpdated)
            Text(
                text = st.stationId,
                color = Color(0xFFFFCC80),
                fontSize = 11.sp,
                modifier = Modifier.offset(
                    x = with(density) { pos.x.toDp() } + 12.dp,
                    y = with(density) { pos.y.toDp() } - 6.dp
                )
            )
        }
        systemMap.jumpPoints.forEach { jp ->
            val pos = toScreen(cameraState, systemMap, jp.coordinates.x, jp.coordinates.y, widthPx, heightPx, playerInterpUpdated)
            Text(
                text = "→ ${jp.targetSystemId}",
                color = Color(0xFFCE93D8),
                fontSize = 8.sp,
                modifier = Modifier.offset(
                    x = with(density) { pos.x.toDp() } + 10.dp,
                    y = with(density) { pos.y.toDp() } - 6.dp
                )
            )
        }

        // Подписи кораблей
        rawShips.forEach { s ->
            val curPos = RenderState.shipFloatPosition(s)
            val interp = renderState.interpolateShipFloat(
                s.shipId,
                curPos
            )
            val pos = cameraState.worldToScreenFloat(
                interp.first, interp.second,
                widthPx, heightPx, systemMap.width, systemMap.height,
                playerInterpUpdated
            )
            val isPlayer = s.shipId == playerShipId
            val label = if (isPlayer) "YOU"
                        else "${s.faction ?: "?"}: ${s.shipId.takeLast(8)}"
            val color = if (isPlayer) Color(0xFFFFEB3B) else Color(0xFFBDBDBD)
            Text(
                text = label,
                color = color,
                fontSize = 9.sp,
                modifier = Modifier.offset(
                    x = with(density) { pos.x.toDp() } + 10.dp,
                    y = with(density) { pos.y.toDp() } + (if (isPlayer) 18.dp else (-5).dp)
                )
            )
        }

        // TD-22c: подписи лута
        rawLoot.forEach { loot ->
            val pos = cameraState.worldToScreenFloat(
                loot.x, loot.y,
                widthPx, heightPx, systemMap.width, systemMap.height,
                playerInterpUpdated
            )
            val itemCount = loot.items.size
            val label = if (itemCount > 0) "📦 $itemCount" else "📦"
            Text(
                text = label,
                color = Color(0xFFFFD54F),
                fontSize = 9.sp,
                modifier = Modifier.offset(
                    x = with(density) { pos.x.toDp() } + 10.dp,
                    y = with(density) { pos.y.toDp() } - 12.dp
                )
            )
        }

        // Combat waypoint label (дистанция в ходах).
        // c.2.2 fix: используем Text + offset вместо drawText (Compose Desktop 1.7.3 bug).
        // TD-63: подписи ходов имеют смысл только в PLANNING — в RESOLVING ход уже идёт.
        if (combatWaypoint != null && worldPhase == org.oncraft.session.api.WorldPhase.PLANNING) {
            val playerShip = session.playerShip()
            if (playerShip != null) {
                // c.2.12: подписи ходов — этот ход зелёный, дальше красный.
                val flightEngine = org.oncraft.flight.engine.FlightEngine()
                val ticksPerTurnLabel = (session as? org.oncraft.app.system.SystemSession)
                    ?.combatState?.resolutionTicksTotal ?: 90
                var simShip = playerShip.copy(
                    targetCoordinates = combatWaypoint,
                    targetFloatX = combatWaypoint.x.toFloat(),
                    targetFloatY = combatWaypoint.y.toFloat()
                )
                val markerPoints = mutableListOf<Pair<Float, Float>>()
                val markerTurns = mutableListOf<Int>()
                for (simTick in 0 until 1200) {
                    simShip = flightEngine.autopilotTick(simShip, systemMap)
                    simShip = simShip.copy(
                        coordinates = org.oncraft.entity.model.Coordinates(
                            simShip.coordinates.x + simShip.velocity.vx.toInt(),
                            simShip.coordinates.y + simShip.velocity.vy.toInt()
                        ),
                        fractionalAccum = org.oncraft.system.state.Velocity(
                            simShip.fractionalAccum.vx + (simShip.velocity.vx - simShip.velocity.vx.toInt()),
                            simShip.fractionalAccum.vy + (simShip.velocity.vy - simShip.velocity.vy.toInt())
                        )
                    )
                    if ((simTick + 1) % ticksPerTurnLabel == 0) {
                        markerPoints += simShip.positionFloat
                        markerTurns += (simTick + 1) / ticksPerTurnLabel
                    }
                    if (simShip.targetCoordinates == null) break
                }
                markerPoints.forEachIndexed { idx, mp ->
                    val mpScr = cameraState.worldToScreenFloat(
                        mp.first, mp.second,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )
                    Text(
                        text = "${markerTurns[idx]}t",
                        color = if (markerTurns[idx] == 1) Color(0xFF66BB6A) else Color(0xFFEF5350),
                        fontSize = 10.sp,
                        modifier = Modifier.offset(
                            x = with(density) { mpScr.x.toDp() } + 6.dp,
                            y = with(density) { mpScr.y.toDp() } - 12.dp
                        )
                    )
                }

                val toPos = cameraState.worldToScreenFloat(
                    combatWaypoint.x.toFloat(),
                    combatWaypoint.y.toFloat(),
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                val dx = (combatWaypoint.x - playerShip.positionFloat.first).toDouble()
                val dy = (combatWaypoint.y - playerShip.positionFloat.second).toDouble()
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                // Прогноз: если корабль стоит (PLANNING), берём крейсерскую скорость автопилота.
                // TODO (TD-7): заменить на safeSpeed / ship.blueprint.maxSpeed.
                val cruiseSpeed = 1.0
                val realSpeed = playerShip.velocity.magnitude
                val speed = if (realSpeed < 0.1) cruiseSpeed else realSpeed
                val ticksPerTurn = 90.0
                val turns = kotlin.math.ceil(dist / (speed * ticksPerTurn)).toInt().coerceAtLeast(1)
                val label = "${turns}t"
                Text(
                    text = label,
                    color = Color(0xFFFFC107),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset(
                        x = with(density) { toPos.x.toDp() } + 12.dp,
                        y = with(density) { toPos.y.toDp() } - 20.dp
                    )
                )
            }
        }

        // c.4.6: WC3-style crit popup — летит вверх, растёт в начале, тухнет.
        if (damagePopupWorldPos != null) {
            val p = damagePopupAnim.value
            if (p < 1f) {
                val dpScr = cameraState.worldToScreenFloat(
                    damagePopupWorldPos!!.first,
                    damagePopupWorldPos!!.second,
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                // Вверх на 60dp.
                val offsetY = -p * 60f
                // Alpha: держится до 60%, потом быстро тухнет.
                val alpha = if (p < 0.6f) 1f else ((1f - p) / 0.4f).coerceIn(0f, 1f)
                // Scale: 1.0 → 1.6 (первые 15%), → 1.2 (до 30%), → 1.0 (остальное).
                val scale = when {
                    p < 0.15f -> 1f + (p / 0.15f) * 0.6f
                    p < 0.30f -> 1.6f - ((p - 0.15f) / 0.15f) * 0.4f
                    else -> 1.2f - ((p - 0.30f) / 0.70f) * 0.2f
                }
                // c.4.6: масштаб зависит от zoom, чтобы не терялся при отдалении.
                val ps = cameraState.pointScale()
                val fontSp = (14f + ps * 0.6f).coerceIn(12f, 36f)
                val shiftRight = 22f
                val shiftUp = 6f
                val popupColor = if (damagePopupIsShield) Color(0xFF42A5F5) else Color(0xFFFF5252)
                Text(
                    text = damagePopupText,
                    style = TextStyle(
                        color = popupColor.copy(alpha = alpha),
                        fontSize = fontSp.sp,
                        fontWeight = FontWeight.Bold,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = alpha * 0.9f),
                            offset = Offset(2f, 2f),
                            blurRadius = 4f
                        )
                    ),
                    modifier = Modifier
                        .offset(
                            x = with(density) { (dpScr.x + shiftRight).toDp() },
                            y = with(density) { (dpScr.y + offsetY - shiftUp).toDp() }
                        )
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                )
            }
        }

        // TD-20.1: HP bar над целью (Box-based, работает вне Canvas)
        if (combatTarget != null) {
            val targetShip = session.state.findShip(combatTarget)
            if (targetShip != null) {
                val tPos = cameraState.worldToScreenFloat(
                    targetShip.positionFloat.first,
                    targetShip.positionFloat.second,
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                val barW = 60.dp
                val barH = 5.dp
                val hullFrac = if (targetShip.ship.maxHullHp > 0)
                    targetShip.ship.hullHp.toFloat() / targetShip.ship.maxHullHp else 0f
                // Решение 2026-10-24: синяя полоса щита убрана — щит больше
                // не пул HP, а процентная редукция. Показывать нечего.
                Box(
                    modifier = Modifier
                        .offset(
                            x = with(density) { tPos.x.toDp() } - 30.dp,
                            y = with(density) { tPos.y.toDp() } - 32.dp
                        )
                        .size(width = barW, height = barH + 2.dp)
                        .background(Color(0x88000000))
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = barW * hullFrac, height = barH)
                            .background(Color(0xFF66BB6A))
                    )
                }
            }
        }

        // Кнопка "Back"
        SoundButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp)
        ) {
            Text("← ${messages.get("ui.back_to_galaxy")}")
        }

        // Заголовок
        Text(
            text = "${messages.get("ui.system")}: ${systemMap.id}",
            color = Color(0xFFFFD54F),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(20.dp)
        )

        // Причина невозможного действия — под заголовком, мигает и гаснет.
        org.oncraft.ui.desktop.systemmap.ActionBlockBanner(
            reason = actionBlockReason,
            eventKey = actionBlockKey,
            onExpired = onActionBlockExpired,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp),
        )

        // Лента прыжков/деспавнов NPC — левый нижний угол, чтобы не мешать HUD.
        if (transferNotices.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 48.dp),
                horizontalAlignment = Alignment.End,
            ) {
                transferNotices.forEach { notice ->
                    Text(
                        text = notice.render(),
                        color = if (notice.destination != null) Color(0xFF8FA6BF) else Color(0xFFE06C75),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(vertical = 1.dp),
                    )
                }
            }
        }

        // Счётчик кораблей
        Text(
            text = "${messages.get("ui.ships")}: ${rawShips.size}",
            color = Color(0xFFB0C4DE),
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)
        )

        // Панель оружия (SR2-модель): гексы внизу по центру.
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (weaponPanelOpen) {
                org.oncraft.ui.desktop.combat.WeaponBar(
                    weapons = weaponChips,
                    selectedSlots = selectedWeaponSlots,
                    onToggle = onToggleWeaponSelect,
                )
                Spacer(Modifier.height(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Кнопка сканера — взаимоисключающий режим с оружием.
                Row(
                    modifier = Modifier
                        .background(
                            if (activeTool == org.oncraft.ui.desktop.world.MapTool.SCAN)
                                Color(0xCC1E3A2E) else Color(0xCC0F172A),
                            RoundedCornerShape(20.dp),
                        )
                        .border(
                            1.dp,
                            if (activeTool == org.oncraft.ui.desktop.world.MapTool.SCAN)
                                Color(0xFF22C55E) else Color(0xFF334155),
                            RoundedCornerShape(20.dp),
                        )
                        .clickable { onToggleScanTool() }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (activeTool == org.oncraft.ui.desktop.world.MapTool.SCAN)
                            "Сканер: выберите цель" else "Сканер",
                        color = if (activeTool == org.oncraft.ui.desktop.world.MapTool.SCAN)
                            Color(0xFF22C55E) else Color(0xFFE2E8F0),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                org.oncraft.ui.desktop.combat.WeaponToggleButton(
                    open = weaponPanelOpen,
                    weaponCount = weaponChips.size,
                    hint = when {
                        !weaponPanelOpen -> null
                        selectedWeaponSlots.isNotEmpty() -> "кликните по врагу"
                        weaponChips.isEmpty() -> null
                        else -> "выберите оружие"
                    },
                    onClick = onToggleWeaponPanel,
                )
            }
        }

        CombatOverlay(
            session = session,
            combatTarget = combatTarget,
            combatLastDamage = combatLastDamage,
            landingProgress = landingProgress,
            landingActive = landingActive,
            worldPhase = worldPhase
        )

        // TD-74 Шов 2: HUD-оверлеи вынесены в SystemMapHud.kt
        if (rmbMenuVisible && rmbMenuPos != null) {
            RmbMenu(
                anchor = rmbMenuPos!!,
                items = rmbMenuItems,
                widthPx = widthPx,
                heightPx = heightPx,
                onItemSelected = {
                    rmbMenuVisible = false
                    rmbMenuItems = emptyList()
                },
            )
        }

        if (!rmbMenuVisible && tooltipVisible && hoveredTooltipId != null && hoveredTooltipScreenPos != null) {
            val tooltipText = hoveredTooltipText
            if (tooltipText != null) {
                HoverTooltip(
                    anchor = hoveredTooltipScreenPos!!,
                    text = tooltipText,
                    widthPx = widthPx,
                    heightPx = heightPx,
                )
            }
        }
    }
}

/**
 * Найти корабль под курсором (SR2-модель наведения).
 *
 * Радиус попадания — 18px: корабли рисуются мелкими, точное попадание
 * мышью было бы пыткой. Чужие корабли проверяются, свой — никогда.
 */
private fun resolveShipHit(
    pos: androidx.compose.ui.geometry.Offset,
    session: FlightSession,
    camera: CameraState,
    map: org.oncraft.space.model.StarSystem,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
    renderState: org.oncraft.ui.desktop.render.RenderState?,
): String? {
    // Радиус 22px: корабли мелкие, точно мышью было бы пыткой.
    // Свой корабль игнорируем.
    val hitRadius = 22f
    val playerId = (session as? org.oncraft.app.system.SystemSession)?.playerShipId
    var bestId: String? = null
    var bestDist = hitRadius * hitRadius
    session.state.ships.values.forEach { ship ->
        if (ship.shipId == playerId) return@forEach
        if (!ship.ship.isAlive) return@forEach
        // Позиция — та же, что в рендере: с интерполяцией и привязкой камеры.
        // Без playerInterp экран уезжал и клик не попадал (баг «дистанция 0»).
        val screen = camera.worldToScreenFloat(
            ship.positionFloat.first, ship.positionFloat.second,
            widthPx, heightPx, map.width, map.height, playerInterp,
        )
        val dx = screen.x - pos.x
        val dy = screen.y - pos.y
        val d2 = dx * dx + dy * dy
        if (d2 < bestDist) {
            bestDist = d2
            bestId = ship.shipId
        }
    }
    return bestId
}

/** TD-22-hull-visual: спрайт корабля по HULL-слоту. null → рендер fallback (кружок). */
private fun resolveShipSprite(
    ship: org.oncraft.system.state.ShipInSpace,
    assetRegistry: org.oncraft.blueprint.engine.AssetRegistry,
    moduleRegistry: org.oncraft.blueprint.model.ModuleRegistry?,
    hullRegistry: org.oncraft.blueprint.model.HullRegistry?,
): androidx.compose.ui.graphics.ImageBitmap? {
    // TD-22-hull-slots: приоритет — hull по ship.hullId.
    // hullId может быть null (маяк без корпуса) — тогда спрайт корабля.
    val newHullBp = ship.ship.hullId?.let { hullRegistry?.get(it) }
    if (newHullBp?.image != null) {
        return org.oncraft.ui.desktop.render.AssetResolver.resolve(
            registry = assetRegistry,
            ref = newHullBp.image,
            "ship:player", "ship",
        )
    }
    // Legacy: HULL-модуль в слоте.
    if (moduleRegistry != null) {
        val hullSlot = ship.ship.slots.firstOrNull {
            it.type == org.oncraft.entity.model.SlotType.HULL && !it.moduleId.isNullOrBlank()
        }
        val oldHullBp = hullSlot?.moduleId?.let { moduleRegistry.get(it) }
        if (oldHullBp?.image != null) {
            return org.oncraft.ui.desktop.render.AssetResolver.resolve(
                registry = assetRegistry,
                ref = oldHullBp.image,
                "ship:player", "ship",
            )
        }
    }
    return null
}

/** TD-22-hull-visual: тир hull (1/2/3) для масштаба. 2 = default. */
private fun hullTierOf(
    ship: org.oncraft.system.state.ShipInSpace,
    hullRegistry: org.oncraft.blueprint.model.HullRegistry?,
): Int {
    val newHullBp = ship.ship.hullId?.let { hullRegistry?.get(it) }
    if (newHullBp != null) return newHullBp.tier.coerceIn(1, 3)
    val hullSlot = ship.ship.slots.firstOrNull { it.type == org.oncraft.entity.model.SlotType.HULL }
    val id = hullSlot?.moduleId ?: return 2
    return id.substringAfterLast("mk", "2").toIntOrNull()?.coerceIn(1, 3) ?: 2
}

/** TD-22-hull-visual: множитель размера по тиру. */
private fun hullSizeMul(tier: Int): Float = when (tier) {
    1 -> 0.85f
    3 -> 1.25f
    else -> 1.0f
}

/**
 * TD-22-engine-visual: пламя из сопел по тиру движка.
 *  - mk1 -> 1 круг, mk2 -> 2 круга, mk3 -> 3 круга (в линию назад).
 *  - Цвет: mk1 оранжевый, mk2 голубой, mk3 фиолетовый.
 *  - Размер/яркость пульсируют от speedRatio (0..1).
 *  - Несколько движков на борту -> сопла разнесены перпендикулярно курсу.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEngineFlames(
    ship: org.oncraft.system.state.ShipInSpace,
    pos: androidx.compose.ui.geometry.Offset,
    pointScale: Float,
    speedRatio: Float,
    /** Смещение качки — то же, что у спрайта: иначе огонь отрывается. */
    bobX: Float = 0f,
) {
    val engines = ship.ship.slots.filter {
        it.type == org.oncraft.entity.model.SlotType.ENGINE &&
            (it.moduleId != null || it.moduleInstanceId != null)
    }
    if (engines.isEmpty()) return

    // Направление «назад» берём из КУРСА корабля, а не из скорости:
    // при торможении или боковом сносе сопла должны смотреть строго назад.
    val backX = (-kotlin.math.cos(ship.heading)).toFloat()
    val backY = (-kotlin.math.sin(ship.heading)).toFloat()
    val perpX = -backY
    val perpY = backX

    // На стоянке остаётся небольшой «тлеющий» факел, иначе движки выглядят мёртвыми.
    val idleGlow = 0.18f
    val intensity = (idleGlow + speedRatio * 0.82f).coerceIn(0f, 1f)

    engines.forEachIndexed { idx, engine ->
        val moduleId = engine.moduleId ?: engine.moduleInstanceId ?: "engine_mk1"
        val tier = moduleId.substringAfterLast("mk", "1").toIntOrNull()?.coerceIn(1, 3) ?: 1

        val sideOffset = if (engines.size > 1) {
            (idx - (engines.size - 1) / 2f) * 4.5f * pointScale
        } else 0f

        val nozzleX = pos.x + bobX + backX * 5f * pointScale + perpX * sideOffset
        val nozzleY = pos.y + backY * 5f * pointScale + perpY * sideOffset

        val baseColor = when (tier) {
            1 -> androidx.compose.ui.graphics.Color(0xFFFFA726)
            2 -> androidx.compose.ui.graphics.Color(0xFF42A5F5)
            else -> androidx.compose.ui.graphics.Color(0xFFAB47BC)
        }
        val coreColor = androidx.compose.ui.graphics.Color(0xFFFFFFFF)

        // Ядро факела — белое пятно у самого сопла, читается даже на мелком зуме.
        drawCircle(
            color = coreColor.copy(alpha = (intensity * 0.75f).coerceIn(0f, 1f)),
            radius = (1.6f * pointScale * (0.5f + intensity * 0.5f)).coerceAtLeast(0.5f),
            center = androidx.compose.ui.geometry.Offset(nozzleX, nozzleY),
        )

        val plumeLength = tier + 1
        for (i in 0 until plumeLength) {
            val dist = (i + 1) * 2.5f * pointScale * (0.6f + intensity * 0.8f)
            val fx = nozzleX + backX * dist
            val fy = nozzleY + backY * dist
            val radius = (2.8f - i * 0.45f) * pointScale * (0.5f + intensity * 0.6f)
            val alpha = ((1f - i * 0.2f).coerceAtLeast(0.35f) * intensity * 0.95f)
            if (alpha < 0.04f) continue
            drawCircle(
                color = baseColor.copy(alpha = alpha.coerceIn(0f, 1f)),
                radius = radius.coerceAtLeast(0.6f),
                center = androidx.compose.ui.geometry.Offset(fx, fy),
            )
        }
    }
}

