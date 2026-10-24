package org.oncraft.ui.desktop.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint

/**
 * Сбор статистики рендера за кадр.
 *
 * ## Зачем
 *
 * Оптимизация без цифр — гадание. Куллинг и LOD работают, но «сколько
 * реально отсеклось» видно только в бою: на статичной сцене может
 * отсекаться ноль объектов, и тогда FPS ничего не говорит.
 *
 * ## Почему mutable
 *
 * Счётчики обнуляются и заполняются в цикле отрисовки — это горячий
 * путь, и создавать по immutable-копии на каждый корабль нельзя.
 * Наружу отдаём готовый снимок [snapshot].
 */
internal class RenderStats {
    var frameMillis: Float = 0f
    var totalShips: Int = 0
    var drawnShips: Int = 0
    var culledShips: Int = 0
    var fullCount: Int = 0
    var spriteCount: Int = 0
    var dotCount: Int = 0

    fun reset() {
        totalShips = 0
        drawnShips = 0
        culledShips = 0
        fullCount = 0
        spriteCount = 0
        dotCount = 0
    }

    fun countLod(lod: ShipLod) {
        when (lod) {
            ShipLod.FULL -> fullCount++
            ShipLod.SPRITE -> spriteCount++
            ShipLod.DOT -> dotCount++
        }
    }

    fun snapshot(): String {
        val fps = if (frameMillis > 0.01f) (1000f / frameMillis).toInt() else 0
        return "FPS: $fps | Total: $totalShips | Rendered: $drawnShips | " +
            "Culled: $culledShips | LOD: F $fullCount / S $spriteCount / D $dotCount"
    }
}

/**
 * Рисует оверлей отладки в левом верхнем углу канваса.
 *
 * Вынесено из `SystemMapView`: там 1800 строк и собственные импорты
 * Skia-моста, а оверлею нужны только `drawIntoCanvas` и `nativeCanvas`.
 */
internal fun DrawScope.drawRenderStatsOverlay(stats: RenderStats) {
    drawRect(
        color = Color(0xCC000000),
        topLeft = Offset(8f, 8f),
        size = Size(430f, 22f),
    )
    drawIntoCanvas { c ->
        c.nativeCanvas.drawString(
            stats.snapshot(),
            14f,
            23f,
            Font(null, 12f),
            Paint().apply { color = 0xFF3FD8FF.toInt() },
        )
    }
}
