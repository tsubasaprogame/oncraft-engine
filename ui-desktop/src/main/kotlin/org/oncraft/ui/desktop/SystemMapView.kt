package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.grid.model.SystemMap
import org.oncraft.system.state.ShipInSpace
import org.oncraft.ui.cli.FlightSession
import org.oncraft.i18n.Messages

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

@Composable
fun SystemMapView(
    session: FlightSession,
    tickCounter: Int,
    prevShips: Map<String, org.oncraft.entity.model.Coordinates>,
    renderAlpha: Float,
    onBack: () -> Unit,
    onPlanetClick: (planetId: String) -> Unit,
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
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val paddingPx = 80f
        val w = (widthPx - paddingPx * 2).coerceAtLeast(1f)
        val h = (heightPx - paddingPx * 2).coerceAtLeast(1f)

        val mapW = systemMap.width.toDouble().coerceAtLeast(1.0)
        val mapH = systemMap.height.toDouble().coerceAtLeast(1.0)

        fun toScreen(x: Int, y: Int): Offset {
            val sx = paddingPx + (x.toDouble() / mapW).toFloat() * w + panOffset.x
            val sy = paddingPx + (y.toDouble() / mapH).toFloat() * h + panOffset.y
            return Offset(sx, sy)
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

        // Слой 1: Canvas — фигуры
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        panOffset += dragAmount
                    }
                }
        ) {
            // Звезда в центре — жёлтый круг
            val starPos = toScreen(systemMap.width / 2, systemMap.height / 2)
            drawCircle(Color(0xFFFF9800), radius = 16f, center = starPos)

            // Jump points — фиолетовые
            systemMap.jumpPoints.forEach { jp ->
                val pos = toScreen(jp.coordinates.x, jp.coordinates.y)
                drawCircle(Color(0xFF9C27B0), radius = 8f, center = pos)
            }

            // Станции — оранжевые квадраты
            systemMap.stations.forEach { st ->
                val pos = toScreen(st.positionAt(tick).x, st.positionAt(tick).y)
                drawRect(
                    color = Color(0xFFFFA726),
                    topLeft = Offset(pos.x - 8f, pos.y - 8f),
                    size = Size(16f, 16f)
                )
            }

            // Планеты — голубые круги
            systemMap.planets.forEach { p ->
                val pos = toScreen(p.positionAt(tick).x, p.positionAt(tick).y)
                drawCircle(Color(0xFF4FC3F7), radius = 12f, center = pos)

                // Луны — серые точки поверх планет
                val planetPos = p.positionAt(tick)
                p.moons.forEach { m ->
                    val mpos = toScreen(
                        m.positionAt(planetPos, tick).x,
                        m.positionAt(planetPos, tick).y
                    )
                    drawCircle(Color(0xFF78909C), radius = 5f, center = mpos)
                }
            }

            // Корабли — жёлтые/цветные точки
            rawShips.forEach { s ->
                val interp = interpolateShip(s.coordinates, prevShips[s.shipId], renderAlpha)
                val pos = toScreen(interp.x, interp.y)
                val isPlayer = s.shipId == playerShipId
                val color = shipColor(s)
                val radius = if (isPlayer) 9f else 6f
                drawCircle(color = color, radius = radius, center = pos)
                if (isPlayer) {
                    drawCircle(
                        color = Color(0xFF000000),
                        radius = radius + 3f,
                        center = pos,
                        style = Stroke(width = 2f)
                    )
                }
            }
        }

        // Слой 2: кликабельные зоны над планетами
        systemMap.planets.forEach { p ->
            val pos = toScreen(p.positionAt(tick).x, p.positionAt(tick).y)
            Box(
                modifier = Modifier
                    .offset(
                        x = with(density) { pos.x.toDp() } - 16.dp,
                        y = with(density) { pos.y.toDp() } - 16.dp
                    )
                    .size(32.dp)
                    .clickable { onPlanetClick(p.planetId) }
            )
        }

        // Слой 2b: кликабельные зоны над лунами
        systemMap.planets.forEach { p ->
            val planetPos = p.positionAt(tick)
            p.moons.forEach { m ->
                val mpos = toScreen(
                    m.positionAt(planetPos, tick).x,
                    m.positionAt(planetPos, tick).y
                )
                Box(
                    modifier = Modifier
                        .offset(
                            x = with(density) { mpos.x.toDp() } - 10.dp,
                            y = with(density) { mpos.y.toDp() } - 10.dp
                        )
                        .size(20.dp)
                        .clickable { onPlanetClick(m.moonId) }
                )
            }
        }

        // Слой 3: Подписи — Text overlay
        systemMap.planets.forEach { p ->
            val pos = toScreen(p.positionAt(tick).x, p.positionAt(tick).y)
            Text(
                text = p.planetId,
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
            text = "${messages.get("ui.system")}: ${systemMap.systemId}",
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
