package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import org.oncraft.ui.cli.FlightSession
import org.oncraft.ui.desktop.render.AssetLoader
import org.oncraft.ui.desktop.render.RenderState
import org.oncraft.ui.desktop.render.CameraState
import org.oncraft.system.state.ShipInSpace
import org.oncraft.i18n.Messages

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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SystemMapView(
    session: FlightSession,
    assetRegistry: org.oncraft.blueprint.engine.AssetRegistry,
    renderState: RenderState,
    cameraState: CameraState,
    onBack: () -> Unit,
    onWorldClick: (org.oncraft.entity.model.Coordinates) -> Unit,
    onWorldDoubleClick: (org.oncraft.entity.model.Coordinates) -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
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

        // Слой 1: Canvas — фигуры
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var rmbDrag = false
                        var lastPos: androidx.compose.ui.geometry.Offset? = null

                        var lmbDownPos: androidx.compose.ui.geometry.Offset? = null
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
                                        rmbDrag = true
                                        lastPos = pos
                                    } else if (event.buttons.isPrimaryPressed) {
                                        lmbDownPos = pos
                                        lmbDownTime = System.currentTimeMillis()
                                        lmbDragDistance = 0f
                                    }
                                }

                                androidx.compose.ui.input.pointer.PointerEventType.Move -> {
                                    if (rmbDrag && lastPos != null) {
                                        val delta = pos - lastPos!!
                                        cameraState.panBy(delta.x, delta.y, scaleUpdated, playerInterpUpdated)
                                        lastPos = pos
                                    } else if (lmbDownPos != null && lastPos != null) {
                                        lmbDragDistance += (pos - lastPos!!).getDistance()
                                    }
                                    lastPos = pos
                                }

                                androidx.compose.ui.input.pointer.PointerEventType.Release -> {
                                    if (rmbDrag && !event.buttons.isSecondaryPressed) {
                                        rmbDrag = false
                                        lastPos = null
                                        System.err.println("[Pointer] RMB release")
                                    }
                                    if (lmbDownPos != null && !event.buttons.isPrimaryPressed) {
                                        val now = System.currentTimeMillis()
                                        val wasDrag = lmbDragDistance > 8f
                                        val wasShortClick = (now - lmbDownTime) < 300L

                                        if (!wasDrag && wasShortClick) {
                                            // Клик ЛКМ. Проверяем двойной
                                            val isDouble = lmbLastClickPos != null
                                                && (now - lmbLastClickTime) < 350L
                                                && (pos - lmbLastClickPos!!).getDistance() < 20f

                                            val world = screenToWorld(pos, widthPxUpdated, heightPxUpdated, playerInterpUpdated)

                                            if (isDouble) {
                                                System.err.println("[Pointer] LMB double-click at $pos")
                                                onWorldDoubleClick(world)
                                                cameraState.followPlayer = true
                                                lmbLastClickPos = null
                                                lmbLastClickTime = 0L
                                            } else {
                                                System.err.println("[Pointer] LMB single-click at $pos")
                                                onWorldClick(world)
                                                lmbLastClickPos = pos
                                                lmbLastClickTime = now
                                            }
                                        }
                                        lmbDownPos = null
                                        lmbDragDistance = 0f
                                    }
                                    lastPos = null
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
            val galaxyBitmap = AssetLoader.load("backgrounds/galaxy.jpg")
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

            // Звезда в центре — спрайт по assetRegistry (fallback — жёлтый круг)
            val starPos = toScreen(systemMap.width / 2, systemMap.height / 2)
            val starPath = assetRegistry.resolvePath(
                systemMap.image,
                "star"
            )
            val starSprite = starPath?.let { AssetLoader.load(it) }
            val starRadius = 90f * pointScale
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
            systemMap.planets.forEach { p ->
                val pos = celestialPos(p.id, p.positionAtFloat(tick))
                val planetRadius = 26f * pointScale
                val planetPath = assetRegistry.resolvePath(
                    p.image,
                    "planet:${p.type.name}",
                    "planet"
                )
                val sprite = planetPath?.let { AssetLoader.load(it) }
                if (sprite != null) {
                    drawSpriteAt(sprite, pos.x, pos.y, planetRadius * 2f)
                } else {
                    drawCircle(Color(0xFF4FC3F7), radius = planetRadius, center = pos)
                }

                // Облака поверх планеты, медленное вращение. Только для HABITABLE.
                val cloudsBitmap = AssetLoader.load("planets/clouds.png")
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
                    val moonPath = assetRegistry.resolvePath(
                        m.image,
                        "moon"
                    )
                    val moonSprite = moonPath?.let { AssetLoader.load(it) }
                    if (moonSprite != null) {
                        drawSpriteAt(moonSprite, mpos.x, mpos.y, moonRadius * 2f)
                    } else {
                        drawCircle(Color(0xFF78909C), radius = moonRadius, center = mpos)
                    }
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

                if (isPlayer) {
                    val sprite = AssetLoader.loadPlayerShip()
val shipSize = 9f * pointScale
                    if (sprite != null) {
                        val headingDegrees = renderState.headingDegreesFor(
                            s.shipId,
                            s.velocity.vx,
                            s.velocity.vy
                        )
                        rotate(degrees = headingDegrees, pivot = pos) {
                            drawImage(
                                image = sprite,
                                dstOffset = IntOffset(
                                    (pos.x - shipSize / 2f).toInt(),
                                    (pos.y - shipSize / 2f).toInt()
                                ),
                                dstSize = IntSize(shipSize.toInt(), shipSize.toInt())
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

        // Кнопка "Back"
        Button(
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


    }
}
