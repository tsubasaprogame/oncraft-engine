package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.ui.cli.FlightSession
import org.oncraft.i18n.Messages
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.exp

private fun lerp(a: Int, b: Int, t: Float): Int =
    (a + (b - a) * t).toInt()

private fun interpolateShip(
    current: org.oncraft.entity.model.Coordinates,
    prev: org.oncraft.entity.model.Coordinates?,
    alpha: Float
): org.oncraft.entity.model.Coordinates {
    if (prev == null) return current
    return org.oncraft.entity.model.Coordinates(
        lerp(prev.x, current.x, alpha),
        lerp(prev.y, current.y, alpha)
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SystemMapView(
    session: FlightSession,
    tickCounter: Int,
    prevShips: Map<String, org.oncraft.entity.model.Coordinates>,
    renderAlpha: Float,
    onBack: () -> Unit,
    onWorldClick: (org.oncraft.entity.model.Coordinates) -> Unit,
    onWorldDoubleClick: (org.oncraft.entity.model.Coordinates) -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    // Регистрируем подписку Compose на tickCounter.
    // Без этого перерисовки при tick не будет.
    @Suppress("UNUSED_EXPRESSION")
    tickCounter
    @Suppress("UNUSED_EXPRESSION")
    renderAlpha
    val systemMap = session.map
    val rawShips = session.state.ships.values.toList()
    val playerShipId = session.playerShip()?.shipId
    val tick = session.state.tick
    val density = LocalDensity.current
    var zoom by remember { mutableStateOf(1f) }
    var cameraCenterX by remember { mutableStateOf(systemMap.width / 2f) }
    var cameraCenterY by remember { mutableStateOf(systemMap.height / 2f) }
    var followPlayer by remember { mutableStateOf(true) }

    BoxWithConstraints(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()

        val mapW = systemMap.width.toDouble().coerceAtLeast(1.0)
        val mapH = systemMap.height.toDouble().coerceAtLeast(1.0)
        val baseScale = minOf(widthPx / mapW.toFloat(), heightPx / mapH.toFloat())
        val scale = baseScale * zoom

        fun toScreen(x: Int, y: Int): Offset {
            val sx = widthPx / 2f + (x - cameraCenterX) * scale
            val sy = heightPx / 2f + (y - cameraCenterY) * scale
            return Offset(sx, sy)
        }

        fun screenToWorld(
            offset: Offset,
            widthNow: Float,
            heightNow: Float,
            scaleNow: Float,
            camX: Float,
            camY: Float
        ): org.oncraft.entity.model.Coordinates {
            val wx = ((offset.x - widthNow / 2f) / scaleNow + camX).toInt()
            val wy = ((offset.y - heightNow / 2f) / scaleNow + camY).toInt()
            return org.oncraft.entity.model.Coordinates(wx, wy)
        }

        fun shipColor(s: org.oncraft.system.state.ShipInSpace): Color {
            val isPlayer = s.shipId == playerShipId
            return when {
                isPlayer -> Color(0xFFFFEB3B)
                s.faction == "pirates" || s.faction == "corsairs" -> Color(0xFFEF5350)
                s.faction == "traders" -> Color(0xFF26A69A)
                else -> Color(0xFF9E9E9E)
            }
        }

        val playerCoordsForCamera = session.playerShip()?.coordinates
        if (followPlayer && playerCoordsForCamera != null) {
            cameraCenterX = playerCoordsForCamera.x.toFloat()
            cameraCenterY = playerCoordsForCamera.y.toFloat()
        }

        // Слой 1: Canvas — фигуры
        val currentWidthPx by rememberUpdatedState(widthPx)
        val currentHeightPx by rememberUpdatedState(heightPx)
        val currentScale by rememberUpdatedState(scale)
        val currentCameraX by rememberUpdatedState(cameraCenterX)
        val currentCameraY by rememberUpdatedState(cameraCenterY)
        val currentFollow by rememberUpdatedState(followPlayer)
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val isSecondary = currentEvent.buttons.isSecondaryPressed
                        val isPrimary = currentEvent.buttons.isPrimaryPressed

                        // ПКМ (или ЛКМ+ПКМ) — панорама
                        if (isSecondary) {
                            var lastPos = down.position
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val delta = change.position - lastPos
                                if (delta.getDistance() > 0f) {
                                    change.consume()
                                    followPlayer = false
                                    cameraCenterX = currentCameraX - delta.x / currentScale
                                    cameraCenterY = currentCameraY - delta.y / currentScale
                                }
                                lastPos = change.position
                            }
                            return@awaitEachGesture
                        }

                        // ЛКМ — tap или double-tap
                        if (!isPrimary) return@awaitEachGesture

                        val downPos = down.position
                        var totalDrag = 0f
                        var lastPos = down.position

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.position - lastPos
                            totalDrag += delta.getDistance()
                            lastPos = change.position
                        }

                        // Если был drag — не клик
                        if (totalDrag > 8f) return@awaitEachGesture

                        // Клик. Проверяем двойной: ждём до 300 мс второй down
                        val world = screenToWorld(
                            downPos, currentWidthPx, currentHeightPx,
                            currentScale, currentCameraX, currentCameraY
                        )

                        val secondDown = withTimeoutOrNull(300L) {
                            awaitFirstDown(requireUnconsumed = false)
                        }

                        if (secondDown != null) {
                            // Двойной клик. Считаем его по первой позиции — если второй в 20px от первого
                            val dx = (secondDown.position.x - downPos.x)
                            val dy = (secondDown.position.y - downPos.y)
                            if (dx * dx + dy * dy < 400f) {
                                // ждём up второго
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == secondDown.id } ?: break
                                    if (!ch.pressed) break
                                }
                                onWorldDoubleClick(world)
                            } else {
                                // второй down в другом месте — это одиночный + новый клик
                                onWorldClick(world)
                            }
                        } else {
                            // Одиночный клик
                            onWorldClick(world)
                        }
                    }
                }
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    val delta = event.changes.first().scrollDelta.y
                    zoom = (zoom * exp(-delta * 0.15f)).coerceIn(0.3f, 30f)
                }
        ) {
            val pointScale = zoom.coerceIn(0.5f, 5f)

            // Звезда в центре — жёлтый круг
            val starPos = toScreen(systemMap.width / 2, systemMap.height / 2)
            drawCircle(Color(0xFFFF9800), radius = 16f * pointScale, center = starPos)

            // Jump points — фиолетовые
            systemMap.jumpPoints.forEach { jp ->
                val pos = toScreen(jp.coordinates.x, jp.coordinates.y)
                drawCircle(Color(0xFF9C27B0), radius = 8f * pointScale, center = pos)
            }

            // Станции — оранжевые квадраты
            systemMap.stations.forEach { st ->
                val pos = toScreen(st.positionAt(tick).x, st.positionAt(tick).y)
                drawRect(
                    color = Color(0xFFFFA726),
                    topLeft = Offset(pos.x - 8f * pointScale, pos.y - 8f * pointScale),
                    size = Size(16f * pointScale, 16f * pointScale)
                )
            }

            // Планеты — голубые круги
            systemMap.planets.forEach { p ->
                val pos = toScreen(p.positionAt(tick).x, p.positionAt(tick).y)
                drawCircle(Color(0xFF4FC3F7), radius = 12f * pointScale, center = pos)

                // Луны — серые точки поверх планет
                val planetPos = p.positionAt(tick)
                p.moons.forEach { m ->
                    val mpos = toScreen(
                        p.positionOfMoon(m, tick).x,
                        p.positionOfMoon(m, tick).y
                    )
                    drawCircle(Color(0xFF78909C), radius = 5f * pointScale, center = mpos)
                }
            }

            // Корабли — жёлтые/цветные точки
            rawShips.forEach { s ->
                val interp = interpolateShip(s.coordinates, prevShips[s.shipId], renderAlpha)
                val pos = toScreen(interp.x, interp.y)
                val isPlayer = s.shipId == playerShipId
                val color = shipColor(s)
                val radius = (if (isPlayer) 9f else 6f) * pointScale
                drawCircle(color = color, radius = radius, center = pos)
                if (isPlayer) {
                    drawCircle(
                        color = Color(0xFF000000),
                        radius = (radius + 3f) * pointScale,
                        center = pos,
                        style = Stroke(width = 2f)
                    )
                }
            }
        }

        // Слой 3: Подписи — Text overlay
        systemMap.planets.forEach { p ->
            val pos = toScreen(p.positionAt(tick).x, p.positionAt(tick).y)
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
            val pos = toScreen(st.positionAt(tick).x, st.positionAt(tick).y)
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
            val interp = interpolateShip(s.coordinates, prevShips[s.shipId], renderAlpha)
            val pos = toScreen(interp.x, interp.y)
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
                    y = with(density) { pos.y.toDp() } + (if (isPlayer) 14.dp else (-5).dp)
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
