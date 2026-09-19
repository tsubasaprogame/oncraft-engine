package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.grid.model.SystemMap

@Composable
fun SystemMapView(
    systemMap: SystemMap,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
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
            // Звезда в (0, 0) — жёлтый круг
            val starPos = toScreen(0, 0)
            drawCircle(Color(0xFFFFE082), radius = 18f, center = starPos)

            // Jump points — фиолетовые
            systemMap.jumpPoints.forEach { jp ->
                val pos = toScreen(jp.coordinates.x, jp.coordinates.y)
                drawCircle(Color(0xFF9C27B0), radius = 8f, center = pos)
            }

            // Станции — оранжевые квадраты
            systemMap.stations.forEach { st ->
                val pos = toScreen(st.coordinates.x, st.coordinates.y)
                drawRect(
                    color = Color(0xFFFFA726),
                    topLeft = Offset(pos.x - 8f, pos.y - 8f),
                    size = Size(16f, 16f)
                )
            }

            // Планеты — голубые круги
            systemMap.planets.forEach { p ->
                val pos = toScreen(p.coordinates.x, p.coordinates.y)
                drawCircle(Color(0xFF4FC3F7), radius = 12f, center = pos)
            }
        }

        // Слой 2: Подписи — Text overlay
        systemMap.planets.forEach { p ->
            val pos = toScreen(p.coordinates.x, p.coordinates.y)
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
            val pos = toScreen(st.coordinates.x, st.coordinates.y)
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
                fontSize = 10.sp,
                modifier = Modifier.offset(
                    x = with(density) { pos.x.toDp() } + 10.dp,
                    y = with(density) { pos.y.toDp() } - 6.dp
                )
            )
        }

        // Кнопка "Back"
        Button(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp)
        ) {
            Text("← Back to Galaxy")
        }

        // Заголовок
        Text(
            text = "System: ${systemMap.systemId}",
            color = Color(0xFFFFD54F),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).padding(20.dp)
        )
    }
}
