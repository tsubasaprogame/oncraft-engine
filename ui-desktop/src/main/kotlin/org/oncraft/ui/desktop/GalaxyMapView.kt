package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.galaxy.model.Galaxy

/**
 * Pure view. Рисует Galaxy на Canvas + подписи систем.
 * Не знает, откуда пришла Galaxy.
 */
@Composable
fun GalaxyMapView(
    galaxy: Galaxy,
    currentSystemId: String,
    modifier: Modifier = Modifier
) {
    val systems = galaxy.systems.values.toList()
    if (systems.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            Text("Galaxy has no systems", color = Color.Red)
        }
        return
    }

    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val paddingPx = 80f
        val w = (widthPx - paddingPx * 2).coerceAtLeast(1f)
        val h = (heightPx - paddingPx * 2).coerceAtLeast(1f)

        val minX = systems.minOf { it.coordinates.x }
        val maxX = systems.maxOf { it.coordinates.x }
        val minY = systems.minOf { it.coordinates.y }
        val maxY = systems.maxOf { it.coordinates.y }
        val rangeX = (maxX - minX).coerceAtLeast(1.0)
        val rangeY = (maxY - minY).coerceAtLeast(1.0)

        fun toScreen(x: Double, y: Double): Offset {
            val sx = paddingPx + ((x - minX) / rangeX).toFloat() * w
            val sy = paddingPx + ((y - minY) / rangeY).toFloat() * h
            return Offset(sx, sy)
        }

        Canvas(Modifier.fillMaxSize()) {
            // Маршруты
            galaxy.routes.forEach { route ->
                val from = galaxy.systems[route.fromSystemId] ?: return@forEach
                val to = galaxy.systems[route.toSystemId] ?: return@forEach
                drawLine(
                    color = Color(0xFF2A3A5A),
                    start = toScreen(from.coordinates.x, from.coordinates.y),
                    end = toScreen(to.coordinates.x, to.coordinates.y),
                    strokeWidth = 2f
                )
            }
            // Системы
            systems.forEach { sys ->
                val pos = toScreen(sys.coordinates.x, sys.coordinates.y)
                val isCurrent = sys.id == currentSystemId
                drawCircle(
                    color = if (isCurrent) Color(0xFFFFD54F) else Color(0xFF4FC3F7),
                    radius = if (isCurrent) 14f else 10f,
                    center = pos
                )
            }
        }

        // Подписи систем (overlay)
        systems.forEach { sys ->
            val pos = toScreen(sys.coordinates.x, sys.coordinates.y)
            val isCurrent = sys.id == currentSystemId
            val offsetX = with(density) { (pos.x).toDp() } + 16.dp
            val offsetY = with(density) { (pos.y).toDp() } - 8.dp
            Text(
                text = sys.name,
                color = if (isCurrent) Color(0xFFFFD54F) else Color(0xFFB0C4DE),
                fontSize = 12.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.offset(x = offsetX, y = offsetY)
            )
        }
    }
}
