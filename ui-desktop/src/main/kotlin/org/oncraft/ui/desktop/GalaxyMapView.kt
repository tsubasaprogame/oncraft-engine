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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.StarSystem

/**
 * Pure view. Рисует Galaxy на Canvas + подписи систем.
 * Поддерживает клик по системе — вызывает onSystemClick.
 */
@Composable
fun GalaxyMapView(
    galaxy: Galaxy,
    currentSystemId: String,
    markers: Map<String, Int>,
    onSystemClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val systems = galaxy.systems.values.toList()
    if (systems.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Galaxy has no systems", color = Color.Red)
        }
        return
    }

    val density = LocalDensity.current
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val paddingXPx = 120f
        val paddingYPx = 80f
        val w = (widthPx - paddingXPx * 2).coerceAtLeast(1f)
        val h = (heightPx - paddingYPx * 2).coerceAtLeast(1f)

        val minX = systems.minOf { it.galaxyCoordinates.x }
        val maxX = systems.maxOf { it.galaxyCoordinates.x }
        val minY = systems.minOf { it.galaxyCoordinates.y }
        val maxY = systems.maxOf { it.galaxyCoordinates.y }
        val rangeX = (maxX - minX).coerceAtLeast(1.0)
        val rangeY = (maxY - minY).coerceAtLeast(1.0)

        fun toScreen(sys: StarSystem): Offset {
            val sx = paddingXPx + ((sys.galaxyCoordinates.x - minX) / rangeX).toFloat() * w + panOffset.x
            val sy = paddingYPx + ((sys.galaxyCoordinates.y - minY) / rangeY).toFloat() * h + panOffset.y
            return Offset(sx, sy)
        }

        // Слой 1: Canvas — маршруты + системы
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
            galaxy.routes.forEach { route ->
                val from = galaxy.systems[route.fromSystemId] ?: return@forEach
                val to = galaxy.systems[route.toSystemId] ?: return@forEach
                drawLine(
                    color = Color(0xFF2A3A5A),
                    start = toScreen(from),
                    end = toScreen(to),
                    strokeWidth = 2f
                )
            }
            systems.forEach { sys ->
                val pos = toScreen(sys)
                val isCurrent = sys.id == currentSystemId
                drawCircle(
                    color = if (isCurrent) Color(0xFFFFD54F) else Color(0xFF4FC3F7),
                    radius = if (isCurrent) 14f else 10f,
                    center = pos
                )
            }
        }

        // Слой 2: кликабельные зоны над системами
        systems.forEach { sys ->
            val pos = toScreen(sys)
            val isCurrent = sys.id == currentSystemId
            Box(
                modifier = Modifier
                    .offset(
                        x = with(density) { pos.x.toDp() } - 25.dp,
                        y = with(density) { pos.y.toDp() } - 25.dp
                    )
                    .size(50.dp)
                    .clickable { onSystemClick(sys.id) }
            )
        }

        // Слой 3: подписи систем
        systems.forEach { sys ->
            val pos = toScreen(sys)
            val isCurrent = sys.id == currentSystemId
            Text(
                text = sys.name,
                color = if (isCurrent) Color(0xFFFFD54F) else Color(0xFFB0C4DE),
                fontSize = 12.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.offset(
                    x = with(density) { (pos.x).toDp() } + 16.dp,
                    y = with(density) { (pos.y).toDp() } - 8.dp
                )
            )
        }

        // Слой 4: маркеры активных миссий
        systems.forEach { sys ->
            val count = markers[sys.id] ?: 0
            if (count > 0) {
                val pos = toScreen(sys)
                Text(
                    text = "⚠ $count",
                    color = Color(0xFFFFA726),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset(
                        x = with(density) { pos.x.toDp() } + 16.dp,
                        y = with(density) { pos.y.toDp() } + 12.dp
                    )
                )
            }
        }
    }
}
