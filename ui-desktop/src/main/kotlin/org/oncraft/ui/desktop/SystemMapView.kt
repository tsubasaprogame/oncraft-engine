package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import org.oncraft.system.state.ShipInSpace
import org.oncraft.i18n.Messages
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.hit.CelestialHit
import org.oncraft.space.model.hit.CelestialScreenInfo
import org.oncraft.space.model.hit.resolveCelestialHit

private fun DrawScope.drawSpriteAt(
    bitmap: ImageBitmap,
    centerX: Float,
    centerY: Float,
    size: Float
) {
    // size — по большей стороне. Меньшая по пропорции.
    val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
    val drawW: Float
    val drawH: Float
    if (aspect >= 1f) {
        drawW = size
        drawH = size / aspect
    } else {
        drawH = size
        drawW = size * aspect
    }
    // translate — Float precision, sub-pixel smoothing.
    translate(left = centerX - drawW / 2f, top = centerY - drawH / 2f) {
        drawImage(
            image = bitmap,
            srcOffset = IntOffset(0, 0),
            srcSize = IntSize(bitmap.width, bitmap.height),
            dstOffset = IntOffset(0, 0),
            dstSize = IntSize(drawW.toInt(), drawH.toInt()),
            filterQuality = FilterQuality.High
        )
    }
}

/**
 * TD-65 §2: контекстные действия радиального RMB-меню.
 * Возвращает список пар (подпись, действие). Максимум 6 секторов — как требует спека.
 *
 * Реализованы наборы, не требующие проброса новых колбэков:
 * пустое / планета / луна / корабль. «Сесть» доступно через onLandRequest.
 */
private fun buildRmbMenuItems(
    session: FlightSession,
    cameraState: CameraState,
    celestials: List<CelestialScreenInfo>,
    screenPos: Offset,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
    onLandRequest: (String) -> Unit,
): List<Pair<String, () -> Unit>> {
    val systemMap = session.map

    // Объект под курсором: корабли приоритетнее celestial.
    val playerShipId = session.playerShip()?.shipId
    var hoveredShip: org.oncraft.system.state.ShipInSpace? = null
    var bestDist = Float.MAX_VALUE
    for (s in session.state.ships.values) {
        if (s.shipId == playerShipId) continue
        val sp = cameraState.worldToScreenFloat(
            s.positionFloat.first, s.positionFloat.second,
            widthPx, heightPx, systemMap.width, systemMap.height, playerInterp
        )
        val d = (sp - screenPos).getDistance()
        if (d <= 25f && d < bestDist) {
            bestDist = d
            hoveredShip = s
        }
    }

    hoveredShip?.let { sh ->
        val shipId = sh.shipId
        val items = mutableListOf<Pair<String, () -> Unit>>()
        // «Приблизиться» — waypoint к текущей позиции цели.
        items += "Приблизиться" to {
            val p = sh.positionFloat
            session.combatSetWaypoint(
                Coordinates(p.first.toInt(), p.second.toInt())
            )
        }
        // TD-72: только выбор цели. Бой начинается отдельно, не отсюда.
        items += "Атаковать" to {
            session.combatSetTarget(shipId)
        }
        // TD-65: «Следовать» убрано — setAutopilotTargetById пишет в targetObjectId,
        // а то же поле использует бой для наведения (конфликт).
        // «Отмена target»
        items += "Отмена target" to {
            session.combatSetTarget(null)
        }
        return items.take(6)
    }

    val cel = resolveCelestialHit(screenPos.x, screenPos.y, celestials)
    when (cel) {
        is CelestialHit.Planet -> {
            val p = systemMap.findPlanet(cel.id)
            if (p != null) {
                val items = mutableListOf<Pair<String, () -> Unit>>()
                items += "Лететь" to {
                    session.combatSetWaypointObject(cel.id, p.positionAt(session.state.tick))
                }
                // TD-65: «Следовать» убрано (см. выше).
                items += "Сесть" to {
                    onLandRequest(cel.id)
                }
                items += "Отмена waypoint" to {
                    session.clearAutopilot()
                }
                return items.take(6)
            }
        }
        is CelestialHit.Moon -> {
            val parent = systemMap.findPlanet(cel.parentPlanetId)
            val moon = parent?.moons?.find { it.id == cel.id }
            if (parent != null && moon != null) {
                val items = mutableListOf<Pair<String, () -> Unit>>()
                items += "Лететь" to {
                    session.combatSetWaypointObject(cel.id, parent.positionOfMoon(moon, session.state.tick))
                }
                // TD-65: «Следовать» убрано (см. выше).
                items += "Сесть" to {
                    onLandRequest(cel.id)
                }
                return items.take(6)
            }
        }
        null -> Unit
    }

    // По пустому: отмены + центрирование.
    return listOf(
        "Отмена waypoint" to {
            session.clearAutopilot()
        },
        "Отмена target" to {
            session.combatSetTarget(null)
        },
        "Центрировать камеру" to {
            cameraState.centerOnPlayer()
        },
    )
}

/**
 * TD-65 §2.5: объект под курсором. Возвращает пару (id, текст) — id нужен
 * как ключ задержки, текст строится отдельно.
 * Приоритет: корабли > celestial (корабли меньше, точнее попасть).
 */
private fun resolveHoverTarget(
    session: FlightSession,
    screenPos: Offset,
    celestials: List<org.oncraft.space.model.hit.CelestialScreenInfo>,
    cameraState: CameraState,
    widthPx: Float,
    heightPx: Float,
    systemMap: org.oncraft.space.model.StarSystem,
    playerInterp: Pair<Float, Float>?,
    tick: Long,
): Pair<String, String>? {
    // 1. Корабли — hit-test в экранных координатах (как в Main.kt, радиус 25f).
    val playerShipId = session.playerShip()?.shipId
    var bestShip: Pair<String, org.oncraft.system.state.ShipInSpace>? = null
    var bestDist = Float.MAX_VALUE
    for (s in session.state.ships.values) {
        if (s.shipId == playerShipId) continue
        val sp = cameraState.worldToScreenFloat(
            s.positionFloat.first, s.positionFloat.second,
            widthPx, heightPx, systemMap.width, systemMap.height, playerInterp
        )
        val d = (sp - screenPos).getDistance()
        if (d <= 25f && d < bestDist) {
            bestDist = d
            bestShip = s.shipId to s
        }
    }
    bestShip?.let { (id, sh) ->
        return id to buildShipTooltip(id, sh, session)
    }

    // 2. Celestial — уже готовый screen-space hit-test.
    val cel = org.oncraft.space.model.hit.resolveCelestialHit(
        screenPos.x, screenPos.y, celestials
    ) ?: return null
    return when (cel) {
        is org.oncraft.space.model.hit.CelestialHit.Planet -> {
            val p = systemMap.findPlanet(cel.id) ?: return null
            cel.id to buildString {
                append("${p.name}\n")
                append("Type: ${p.type}\n")
                append("Population: ${p.population}")
            }
        }
        is org.oncraft.space.model.hit.CelestialHit.Moon -> {
            val parent = systemMap.findPlanet(cel.parentPlanetId)
            val m = parent?.moons?.find { it.id == cel.id } ?: return null
            cel.id to "${m.name}\nParent: ${parent.name}"
        }
    }
}

/** TD-65 §2.5: текст тултипа для корабля (NPC или враг). */
private fun buildShipTooltip(
    id: String,
    sh: org.oncraft.system.state.ShipInSpace,
    session: FlightSession,
): String {
    val ship = sh.ship
    val playerShip = session.playerShip()
    val dist = if (playerShip != null) {
        val dx = (sh.positionFloat.first - playerShip.positionFloat.first).toDouble()
        val dy = (sh.positionFloat.second - playerShip.positionFloat.second).toDouble()
        kotlin.math.sqrt(dx * dx + dy * dy).toInt()
    } else 0
    return buildString {
        append("${ship.name}\n")
        append("Hull: ${ship.hullHp}/${ship.maxHullHp}\n")
        append("Shield: ${ship.shieldHp}/${ship.maxShieldHp}\n")
        append("Dist: $dist\n")
        append("Faction: ${sh.faction}")
    }
}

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
    // TD-65 §2: колбэки действий радиального меню, требующие состояния из Main.kt.
    onLandRequest: (String) -> Unit = {},
) {
    // Явное чтение Compose state — регистрирует зависимости recompose.
    // Без этого Canvas { } кешируется, prevCelestial/alpha не обновляются.
    val alphaNow = renderState.currentAlpha()
    val tickCounterNow = renderState.tickCounter
    val prevShipsNow = renderState.prevShips
    val prevCelestialNow = renderState.prevCelestial
    val camFollowNow = cameraState.followPlayer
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

    // c.4.1: анимация выстрела — 300 мс на появление + затухание.
    var shotsAnimProgress by remember {
        mutableStateOf(1f)
    }
    androidx.compose.runtime.LaunchedEffect(combatShots) {
        if (combatShots.isNotEmpty()) {
            shotsAnimProgress = 0f
            val startNs = System.nanoTime()
            val durationNs = 300_000_000L
            while (shotsAnimProgress < 1f) {
                androidx.compose.runtime.withFrameNanos { now ->
                    shotsAnimProgress = ((now - startNs) / durationNs.toFloat()).coerceIn(0f, 1f)
                }
            }
        } else {
            shotsAnimProgress = 1f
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

    // c.4.4: взрыв при смерти цели — 600 мс, расширяющийся круг + fade.
    // Детект: HP цели упал до 0.
    var explosionProgress by remember {
        mutableStateOf(1f)
    }
    var explosionPos by remember {
        mutableStateOf<Pair<Float, Float>?>(null)
    }
    val targetShipForExplosion = combatTarget?.let { session.state.findShip(it) }
    androidx.compose.runtime.LaunchedEffect(targetShipForExplosion?.ship?.hullHp) {
        val hp = targetShipForExplosion?.ship?.hullHp ?: return@LaunchedEffect
        if (hp <= 0 && targetShipForExplosion.ship.isAlive == false) {
            explosionPos = targetShipForExplosion.positionFloat
            explosionProgress = 0f
            val startNs = System.nanoTime()
            val durationNs = 600_000_000L
            while (explosionProgress < 1f) {
                androidx.compose.runtime.withFrameNanos { now ->
                    explosionProgress = ((now - startNs) / durationNs.toFloat()).coerceIn(0f, 1f)
                }
            }
            explosionPos = null
        }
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

    // c.7.2: trail-fade — направление и яркость сохраняются, плавное затухание.
    var trailDirX by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0f) }
    var trailDirY by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0f) }
    var trailFade by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0f) }
    var trailLen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0f) }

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
        androidx.compose.runtime.mutableStateOf<List<Pair<String, () -> Unit>>>(emptyList())
    }
    var rmbMenuSizePx by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }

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
    androidx.compose.runtime.LaunchedEffect(rmbMenuVisible) {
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

    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            androidx.compose.runtime.withFrameNanos { _ ->
                val ps = session.playerShip()
                if (ps != null) {
                    val speed = ps.velocity.magnitude.toFloat()
                    if (speed > 0.15f) {
                        trailDirX = (ps.velocity.vx / speed).toFloat()
                        trailDirY = (ps.velocity.vy / speed).toFloat()
                        trailLen = (speed * 40f).coerceAtMost(35f)
                        trailFade = 1f
                    } else {
                        trailFade = (trailFade - 0.06f).coerceAtLeast(0f)
                        trailLen *= 0.94f
                    }
                }
            }
        }
    }

    val systemMap = session.map
    val rawShips = session.state.ships.values.toList()
    val playerShipId = session.playerShip()?.shipId
    val tick = session.state.tick
    val density = LocalDensity.current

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

        fun toScreen(x: Int, y: Int): Offset =
            cameraState.worldToScreen(
                org.oncraft.entity.model.Coordinates(x, y),
                widthPx, heightPx, systemMap.width, systemMap.height,
                playerInterpUpdated
            )

        fun screenToWorld(
            offset: Offset,
            widthNow: Float,
            heightNow: Float,
            playerNow: Pair<Float, Float>?
        ): org.oncraft.entity.model.Coordinates =
            cameraState.screenToWorld(
                offset, widthNow, heightNow, systemMap.width, systemMap.height,
                playerNow
            )

        fun shipColor(s: org.oncraft.system.state.ShipInSpace): Color {
            val isPlayer = s.shipId == playerShipId
            return when {
                isPlayer -> Color(0xFFFFEB3B)
                s.faction == "pirates" || s.faction == "corsairs" -> Color(0xFFEF5350)
                s.faction == "traders" -> Color(0xFF26A69A)
                else -> Color(0xFF9E9E9E)
            }
        }

        fun celestialPos(
            id: String,
            curFloat: Pair<Float, Float>
        ): Offset {
            val interp = renderState.interpolateCelestial(id, curFloat)
            return cameraState.worldToScreenFloat(
                interp.first,
                interp.second,
                widthPx,
                heightPx,
                systemMap.width,
                systemMap.height,
                playerInterpUpdated
            )
        }

        // TD-57: screen-space celestial list, rebuilt each draw frame.
        // Hoisted so pointerInput (below) reads the same instance.
        val celestials = remember { mutableStateListOf<CelestialScreenInfo>() }

        // Слой 1: Canvas — фигуры
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var rmbDrag = false
                        var rmbDownPos: androidx.compose.ui.geometry.Offset? = null

                        var lmbDownPos: androidx.compose.ui.geometry.Offset? = null
                        // TD-65 fix: отдельные last-позиции для ЛКМ-drag и ПКМ-панорамы.
                        var lmbLastPos: androidx.compose.ui.geometry.Offset? = null
                        var rmbLastPos: androidx.compose.ui.geometry.Offset? = null
                        var lmbDownTime: Long = 0L
                        var lmbLastClickPos: androidx.compose.ui.geometry.Offset? = null
                        var lmbLastClickTime: Long = 0L
                        var lmbDragDistance = 0f

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            val pos = change.position

                            when (event.type) {
                                androidx.compose.ui.input.pointer.PointerEventType.Press -> {
                                    if (event.buttons.isSecondaryPressed) {
                                        // TD-65 §2 (инверсия): ПКМ открывает меню СРАЗУ.
                                        // Панорама — если удерживая ПКМ двинуть мышь > 8px (см. Move).
                                        rmbDownPos = pos
                                        rmbLastPos = pos
                                        // TD-65: меню — только в PLANNING. В RESOLVING ПКМ
                                        // остаётся только панорамой (навигация, не команда).
                                        if (session.worldPhase == org.oncraft.session.api.WorldPhase.PLANNING) {
                                            rmbMenuPos = pos
                                            rmbMenuVisible = true
                                        }
                                    }
                                    if (event.buttons.isPrimaryPressed) {
                                        lmbDownPos = pos
                                        lmbLastPos = pos
                                        lmbDownTime = System.currentTimeMillis()
                                        lmbDragDistance = 0f
                                    }
                                }

                                androidx.compose.ui.input.pointer.PointerEventType.Move -> {
                                    val down = rmbDownPos
                                    if (down != null) {
                                        // TD-65 §2 (инверсия): движение > 8px при зажатой ПКМ —
                                        // это панорама, меню закрывается.
                                        if (!rmbDrag && (pos - down).getDistance() > 8f) {
                                            rmbDrag = true
                                            rmbMenuVisible = false
                                            rmbMenuItems = emptyList()
                                        }
                                    }
                                    // TD-65 fix: панорама и ЛКМ-drag используют СВОИ last-позиции.
                                    // Раньше обе ходили в общий lastPos — отпускание одной кнопки
                                    // обнуляло его для другой, и lmbDragDistance накапливался
                                    // от чужой точки → клик отбрасывался как drag.
                                    if (rmbDrag && rmbLastPos != null) {
                                        val delta = pos - rmbLastPos!!
                                        cameraState.panBy(delta.x, delta.y, scaleUpdated, playerInterpUpdated)
                                        rmbLastPos = pos
                                    }
                                    val lmbDown = lmbDownPos
                                    if (lmbDown != null) {
                                        val lmbLast = lmbLastPos
                                        if (lmbLast != null) {
                                            lmbDragDistance += (pos - lmbLast).getDistance()
                                        }
                                        lmbLastPos = pos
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
                                    if (!event.buttons.isSecondaryPressed && rmbDownPos != null) {
                                        // Если меню открыто и мышь не двигалась — оставляем его
                                        // (выбор пункта обрабатывается кликом по пункту, см. рендер).
                                        rmbDrag = false
                                        rmbDownPos = null
                                        rmbLastPos = null
                                    }
                                    if (lmbDownPos != null && !event.buttons.isPrimaryPressed) {
                                        val now = System.currentTimeMillis()
                                        val wasDrag = lmbDragDistance > 8f
                                        val wasShortClick = (now - lmbDownTime) < 300L

                                        if (!wasDrag && wasShortClick) {
                                            // TD-63 шаг 5: клик обрабатывается ЕДИНООБРАЗНО —
                                            // и в бою, и вне боя. Бой больше не меняет способ клика.
                                            val world = screenToWorld(pos, widthPxUpdated, heightPxUpdated, playerInterpUpdated)

                                            // TD-57: screen-space celestial hit-test.
                                            val celestialHit = resolveCelestialHit(pos.x, pos.y, celestials)

                                            val isDouble = lmbLastClickPos != null
                                                && (now - lmbLastClickTime) < 350L
                                                && (pos - lmbLastClickPos!!).getDistance() < 20f

                                            if (isDouble) {
                                                onWorldDoubleClick(world, celestialHit)
                                                lmbLastClickPos = null
                                                lmbLastClickTime = 0L
                                            } else {
                                                onWorldClick(world, celestialHit)
                                                lmbLastClickPos = pos
                                                lmbLastClickTime = now
                                            }
                                        }
                                        lmbDownPos = null
                                        lmbLastPos = null
                                        lmbDragDistance = 0f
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

            // Фон галактики — растянуть на весь экран (cover).
            val galaxyBitmap = AssetResolver.resolveByConvention("galaxy", "backgrounds/%s.jpg")
            if (galaxyBitmap != null) {
                val imgW = galaxyBitmap.width.toFloat()
                val imgH = galaxyBitmap.height.toFloat()
                val scrW = size.width
                val scrH = size.height
                // cover: масштаб max, обрезая края
                val scaleX = scrW / imgW
                val scaleY = scrH / imgH
                val coverScale = maxOf(scaleX, scaleY)
                // Запас 1.8x от cover — чтобы параллакс-смещение не оголяло края.
                val drawW = imgW * coverScale * 1.8f
                val drawH = imgH * coverScale * 1.8f
                // Параллакс: сдвиг от центра карты (mapWidth/2, mapHeight/2), 20%.
                val mapCenterX = systemMap.width / 2f
                val mapCenterY = systemMap.height / 2f
                val parallaxFactor = 0.6f
                val (camX, camY) = cameraState.resolveCenter(playerInterpUpdated)
                val parallaxX = -(camX - mapCenterX) * parallaxFactor
                val parallaxY = -(camY - mapCenterY) * parallaxFactor
                // Центрируем + параллакс.
                val offsetX = (scrW - drawW) / 2f + parallaxX
                val offsetY = (scrH - drawH) / 2f + parallaxY
                drawImage(
                    image = galaxyBitmap,
                    dstOffset = IntOffset(offsetX.toInt(), offsetY.toInt()),
                    dstSize = IntSize(drawW.toInt(), drawH.toInt())
                )
            }

            // Звезда в центре — спрайт через AssetResolver (fallback — жёлтый круг)
            val starPos = toScreen(systemMap.width / 2, systemMap.height / 2)
            val starSprite = AssetResolver.resolve(
                registry = assetRegistry,
                ref = systemMap.image,
                "star",
                "celestial",
            )
            val starRadius = 90f * pointScale
            // c.6.3: мягкий ореол звезды (был слишком большой — уменьшили).
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFFFFB74D).copy(alpha = 0.45f),
                    0.35f to Color(0xFFFF9800).copy(alpha = 0.20f),
                    1f to Color.Transparent,
                    center = starPos,
                    radius = starRadius * 1.35f
                ),
                radius = starRadius * 1.35f,
                center = starPos
            )
            if (starSprite != null) {
                drawSpriteAt(starSprite, starPos.x, starPos.y, starRadius * 2f)
            } else {
                drawCircle(Color(0xFFFF9800), radius = 32f * pointScale, center = starPos)
            }

            // Jump points — фиолетовые
            systemMap.jumpPoints.forEach { jp ->
                val pos = toScreen(jp.coordinates.x, jp.coordinates.y)
                drawCircle(Color(0xFF9C27B0), radius = 10f * pointScale, center = pos)
            }

            // Станции — оранжевые квадраты
            systemMap.stations.forEach { st ->
                val pos = celestialPos("st:${st.stationId}", st.positionAtFloat(tick))
                drawRect(
                    color = Color(0xFFFFA726),
                    topLeft = Offset(pos.x - 10f * pointScale, pos.y - 10f * pointScale),
                    size = Size(20f * pointScale, 20f * pointScale)
                )
            }

            // Планеты — спрайт по assetRegistry (fallback — голубой круг)
            celestials.clear()
            systemMap.planets.forEach { p ->
                val pos = celestialPos(p.id, p.positionAtFloat(tick))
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
                    val mpos = celestialPos("moon:${m.id}", p.positionOfMoonFloat(m, tick))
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

            // Combat waypoint preview (c.2.12): линия до флага + точка каждые N тиков.
            if (combatWaypoint != null) {
                val playerShip = session.playerShip()
                if (playerShip != null) {
                    // N = resolutionTicksTotal из CombatState (не хардкод).
                    val ticksPerTurn = (session as? org.oncraft.app.system.SystemSession)
                        ?.combatState?.resolutionTicksTotal ?: 90

                    // Симуляция автопилота: путь от корабля до флага.
                    val flightEngine = org.oncraft.flight.engine.FlightEngine()
                    var simShip = playerShip.copy(
                        targetCoordinates = combatWaypoint,
                        targetFloatX = combatWaypoint.x.toFloat(),
                        targetFloatY = combatWaypoint.y.toFloat()
                    )
                    val simPoints = mutableListOf<Pair<Float, Float>>()
                    simPoints += simShip.positionFloat
                    // c.2.12: 1200 тиков = 40 ходов — потолок для очень длинных путей.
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
                        simPoints += simShip.positionFloat
                        if (simShip.targetCoordinates == null) break
                    }

                    val shipScr = cameraState.worldToScreenFloat(
                        simPoints[0].first, simPoints[0].second,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )
                    val flagScr = cameraState.worldToScreenFloat(
                        combatWaypoint.x.toFloat(), combatWaypoint.y.toFloat(),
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

            // TD-20.1: подсветка цели
            if (s.shipId == combatTarget) {
                drawCircle(
                    color = Color(0xFFFF5252),
                    radius = 14f * pointScale,
                    center = pos,
                    style = Stroke(width = 2f)
                )
            }

            // c.4.1: луч выстрела с анимацией (растёт + затухает за 300 мс).
            if (combatShots.isNotEmpty() && shotsAnimProgress < 1f) {
                combatShots.filter { it.shooterId == s.shipId }.forEach { shot ->
                    val fromScr = cameraState.worldToScreenFloat(
                        shot.fromX, shot.fromY,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )
                    val toScr = cameraState.worldToScreenFloat(
                        shot.toX, shot.toY,
                        widthPx, heightPx, systemMap.width, systemMap.height,
                        playerInterpUpdated
                    )

                    // progress 0..0.5: луч растёт, alpha=1.
                    // progress 0.5..1: луч затухает, alpha падает.
                    val p = shotsAnimProgress
                    val growP = (p * 2f).coerceAtMost(1f)
                    val fadeP = ((p - 0.5f) * 2f).coerceAtLeast(0f)
                    val alpha = (1f - fadeP).coerceIn(0f, 1f)

                    val endX = fromScr.x + (toScr.x - fromScr.x) * growP
                    val endY = fromScr.y + (toScr.y - fromScr.y) * growP

                    // Основной луч — жёлтый.
                    drawLine(
                        color = Color(0xFFFFEB3B).copy(alpha = alpha),
                        start = fromScr,
                        end = androidx.compose.ui.geometry.Offset(endX, endY),
                        strokeWidth = 2.5f
                    )
                    // Дополнительная тонкая обводка — эффект свечения.
                    drawLine(
                        color = Color(0xFFFFF59D).copy(alpha = alpha * 0.6f),
                        start = fromScr,
                        end = androidx.compose.ui.geometry.Offset(endX, endY),
                        strokeWidth = 1f
                    )
                }
            }

                if (isPlayer) {
                    val sprite = AssetResolver.resolve(
                        registry = assetRegistry,
                        ref = null,
                        "ship:player",
                        "ship",
                        "npc",
                    )
                    // c.2.8: при посадке ship сжимается, при take-off растёт из 0.
                    // c.2.9: только прозрачность, без shrink.
                    val shipSize = 11f * pointScale
                    // c.7.2: trails с плавным затуханием.
                    if (trailFade > 0.01f && (trailDirX != 0f || trailDirY != 0f)) {
                        val steps = 6
                        for (i in 1..steps) {
                            val f = i.toFloat() / steps
                            val tx = pos.x - trailDirX * trailLen * f * pointScale
                            val ty = pos.y - trailDirY * trailLen * f * pointScale
                            val tr = (5f - i * 0.7f) * pointScale
                            val ta = ((1f - f) * 0.55f * trailFade)
                            if (ta > 0.01f) {
                                drawCircle(
                                    color = Color(0xFFFFB74D).copy(alpha = ta),
                                    radius = tr.coerceAtLeast(1f),
                                    center = androidx.compose.ui.geometry.Offset(tx, ty)
                                )
                                // Яркое ядро.
                                drawCircle(
                                    color = Color(0xFFFFF59D).copy(alpha = ta * 0.7f),
                                    radius = (tr * 0.5f).coerceAtLeast(0.5f),
                                    center = androidx.compose.ui.geometry.Offset(tx, ty)
                                )
                            }
                        }
                    }
                    if (sprite != null) {
                        val headingDegrees = renderState.headingDegreesFor(
                            s.shipId,
                            s.velocity.vx,
                            s.velocity.vy
                        )
                        val alpha = when {
                            landingActive -> 1f - landingProgress
                            takeoffActive -> takeoffProgress
                            else -> 1f
                        }
                        // c.2.9 fix: сохраняем пропорции спрайта (98x75), не растягиваем в квадрат.
                        val aspect = sprite.width.toFloat() / sprite.height.toFloat()
                        val drawW = if (aspect >= 1f) shipSize else shipSize * aspect
                        val drawH = if (aspect >= 1f) shipSize / aspect else shipSize
                        rotate(degrees = headingDegrees, pivot = pos) {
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
                    val color = shipColor(s)
                    val radius = 5f * pointScale
                    drawCircle(color = color, radius = radius, center = pos)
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

            // c.4.4: взрыв смерти.
            if (explosionProgress < 1f && explosionPos != null) {
                val ep = cameraState.worldToScreenFloat(
                    explosionPos!!.first,
                    explosionPos!!.second,
                    widthPx, heightPx, systemMap.width, systemMap.height,
                    playerInterpUpdated
                )
                val p = explosionProgress
                // Радиус 6 -> 60. Alpha 1 -> 0.
                val r = 6f + p * 54f
                val alpha = (1f - p).coerceIn(0f, 1f)

                // Внешний круг — оранжевый.
                drawCircle(
                    color = Color(0xFFFF6D00).copy(alpha = alpha * 0.9f),
                    radius = r,
                    center = ep,
                    style = Stroke(width = 3f)
                )
                // Внутренний круг — жёлтый, меньше.
                drawCircle(
                    color = Color(0xFFFFEB3B).copy(alpha = alpha * 0.7f),
                    radius = r * 0.7f,
                    center = ep,
                    style = Stroke(width = 2f)
                )
                // Ядро — красное, полупрозрачное, сужается к центру.
                drawCircle(
                    color = Color(0xFFFF1744).copy(alpha = alpha * 0.5f),
                    radius = r * 0.4f,
                    center = ep,
                    style = androidx.compose.ui.graphics.drawscope.Fill
                )
            }


        }

        // Слой 3: Подписи — Text overlay
        systemMap.planets.forEach { p ->
            val pos = celestialPos(p.id, p.positionAtFloat(tick))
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
            val pos = celestialPos("st:${st.stationId}", st.positionAtFloat(tick))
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
            val pos = toScreen(jp.coordinates.x, jp.coordinates.y)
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
                val shieldFrac = if (targetShip.ship.maxShieldHp > 0)
                    targetShip.ship.shieldHp.toFloat() / targetShip.ship.maxShieldHp else 0f
                Box(
                    modifier = Modifier
                        .offset(
                            x = with(density) { tPos.x.toDp() } - 30.dp,
                            y = with(density) { tPos.y.toDp() } - 32.dp
                        )
                        .size(width = barW, height = barH * 2 + 2.dp)
                        .background(Color(0x88000000))
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = barW * shieldFrac, height = barH)
                            .background(Color(0xFF42A5F5))
                    )
                    Box(
                        modifier = Modifier
                            .offset(y = barH + 2.dp)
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

        // Счётчик кораблей
        Text(
            text = "${messages.get("ui.ships")}: ${rawShips.size}",
            color = Color(0xFFB0C4DE),
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)
        )

        CombatOverlay(
            session = session,
            combatTarget = combatTarget,
            combatLastDamage = combatLastDamage,
            landingProgress = landingProgress,
            landingActive = landingActive,
            autoContinue = autoContinue,
            onToggleAutoContinue = onToggleAutoContinue,
            worldPhase = worldPhase
        )

        // TD-65 §2: радиальное RMB-меню. Открывается удержанием ПКМ > 250 мс без движения.
        if (rmbMenuVisible && rmbMenuPos != null) {
            val anchor = rmbMenuPos!!
            val gapPx = with(density) { 12.dp.toPx() }
            val itemWidth = with(density) { 150.dp.toPx() }
            // До первого onSizeChanged (IntSize.Zero) используем консервативную оценку —
            // иначе переворот не срабатывает на первом кадре и меню улетает за экран.
            // ВАЖНО: оценка должна быть НЕ МЕНЬШЕ реальной высоты, иначе фон вылезет за край.
            // Реальная высота пункта = text(12.sp ~ 17px) + padding(vertical 5.dp *2) ~= 27dp,
            // плюс padding колонки (4.dp *2) и border (1.dp *2). Берём с запасом.
            val measuredH = rmbMenuSizePx.height.toFloat()
            val itemFullH = with(density) { 30.dp.toPx() }
            val columnChrome = with(density) { 12.dp.toPx() }
            val mh = if (measuredH > 0f) measuredH
            else rmbMenuItems.size * itemFullH + columnChrome
            val realW = if (rmbMenuSizePx.width > 0) rmbMenuSizePx.width.toFloat()
            else itemWidth
            var mx = anchor.x + gapPx
            var my = anchor.y + gapPx
            // Правый край — переворачиваем влево.
            if (mx + realW > widthPx) mx = anchor.x - realW - gapPx
            // Жёсткий клэмп в границы вьюпорта.
            mx = mx.coerceIn(0f, (widthPx - realW).coerceAtLeast(0f))
            // Нижний край — переворачиваем вверх.
            if (my + mh > heightPx) my = anchor.y - mh - gapPx
            // Верхний край — прижимаем внутрь.
            my = my.coerceIn(0f, (heightPx - mh).coerceAtLeast(0f))

            Column(
                modifier = Modifier
                    .offset { IntOffset(mx.toInt(), my.toInt()) }
                    .onSizeChanged { rmbMenuSizePx = it }
                    .width(with(density) { 150.dp })
                    .background(Color(0xF0101828), RoundedCornerShape(6.dp))
                    .border(1.dp, Color(0xFF3A4A63), RoundedCornerShape(6.dp))
                    .padding(vertical = 4.dp)
            ) {
                rmbMenuItems.forEach { (label, action) ->
                    // TD-65 §2: подсветка пункта при наведении.
                    val itemInteraction = remember(label) {
                        androidx.compose.foundation.interaction.MutableInteractionSource()
                    }
                    val itemHovered by itemInteraction.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (itemHovered) Color(0xFF2A3A55) else Color.Transparent
                            )
                            .hoverable(itemInteraction)
                            .pointerInput(label, rmbMenuPos) {
                                detectTapGestures(
                                    onTap = {
                                        action()
                                        rmbMenuVisible = false
                                        rmbMenuItems = emptyList()
                                    }
                                )
                            }
                    ) {
                        Text(
                            text = label,
                            color = if (itemHovered) Color(0xFFFFFFFF) else Color(0xFFE0E6F0),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // TD-65 §2.5: hover-тултип. Рисуется поверх карты, у краёв переворачивается внутрь.
        if (!rmbMenuVisible && tooltipVisible && hoveredTooltipId != null && hoveredTooltipScreenPos != null) {
            val anchor = hoveredTooltipScreenPos!!
            val tooltipText = hoveredTooltipText
            if (tooltipText != null) {
                // Смещение +15px вправо-вниз от курсора (спека §2.5).
                val gapPx = with(density) { 15.dp.toPx() }
                var x = anchor.x + gapPx
                var y = anchor.y + gapPx
                // Переворот у краёв: если не помещается — отзеркалить в другую сторону.
                val tw = tooltipSizePx.width.toFloat()
                val th = tooltipSizePx.height.toFloat()
                if (tw > 0f && x + tw > widthPx) {
                    x = anchor.x - tw - gapPx
                }
                if (th > 0f && y + th > heightPx) {
                    y = anchor.y - th - gapPx
                }
                x = x.coerceAtLeast(0f)
                y = y.coerceAtLeast(0f)

                Box(
                    modifier = Modifier
                        .offset { IntOffset(x.toInt(), y.toInt()) }
                        .background(Color(0xE6101828), RoundedCornerShape(4.dp))
                        .border(1.dp, Color(0xFF3A4A63), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .onSizeChanged { tooltipSizePx = it }
                ) {
                    Text(
                        text = tooltipText,
                        color = Color(0xFFE0E6F0),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }


    }
}

@Composable
private fun CombatOverlay(
    session: FlightSession,
    combatTarget: String?,
    combatLastDamage: Int = 0,
    landingProgress: Float = 0f,
    landingActive: Boolean = false,
    autoContinue: Boolean = false,
    onToggleAutoContinue: (Boolean) -> Unit = {},
    worldPhase: org.oncraft.session.api.WorldPhase = org.oncraft.session.api.WorldPhase.PLANNING
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        ) {
            // TD-63 шаг 5: единый цикл — мир и бой используют одну фазу.
            val (phaseLabel, phaseColor) = when (worldPhase) {
                org.oncraft.session.api.WorldPhase.PLANNING ->
                    "Turn: Planning" to Color(0xFFFFC107)
                org.oncraft.session.api.WorldPhase.RESOLVING ->
                    "Turn: In progress" to Color(0xFFF44336)
            }
            Box(
                modifier = Modifier
                    .background(phaseColor, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(phaseLabel, color = Color.White, fontWeight = FontWeight.Bold)
            }

            // TD-20.1: цель — показывается и в бою, и вне боя, если цель выбрана.
            if (combatTarget != null) {
                val targetShip = session.state.findShip(combatTarget)
                if (targetShip != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Target: ${targetShip.ship.name}",
                        color = Color.White,
                        fontSize = 11.sp
                    )
                    val playerShip = session.playerShip()
                    val dist = if (playerShip != null) {
                        val dx = (targetShip.positionFloat.first - playerShip.positionFloat.first).toDouble()
                        val dy = (targetShip.positionFloat.second - playerShip.positionFloat.second).toDouble()
                        kotlin.math.sqrt(dx * dx + dy * dy).toInt()
                    } else 0
                    Text(
                        text = "Hull ${targetShip.ship.hullHp}/${targetShip.ship.maxHullHp}  Shield ${targetShip.ship.shieldHp}/${targetShip.ship.maxShieldHp}",
                        color = Color(0xFFFFCC80),
                        fontSize = 11.sp
                    )
                    Text(
                        text = "Dist: $dist",
                        color = if (dist <= 200) Color(0xFF81C784) else Color(0xFFE57373),
                        fontSize = 11.sp
                    )
                    if (combatLastDamage > 0) {
                        Text(
                            text = "Last hit: -$combatLastDamage",
                            color = Color(0xFFFF8A80),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
