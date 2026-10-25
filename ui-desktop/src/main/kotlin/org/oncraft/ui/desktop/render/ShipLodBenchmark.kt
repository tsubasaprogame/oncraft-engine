package org.oncraft.ui.desktop.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Стенд для замера: сколько кораблей держит Canvas при LOD и без него.
 *
 * ## Что именно замеряется
 *
 * Не «FPS» — в headless-тестах его нет. Замеряется **время отрисовки
 * одного кадра** в миллисекундах; бюджет 60 fps — 16.6 мс.
 *
 * ## Координаты нормализованные
 *
 * `BenchmarkShip.x/y` заданы в диапазоне 0..1 относительно viewport,
 * а не в пикселях. Причина: `Modifier.size(1280.dp)` на Desktop может
 * дать фактический канвас 1024px, и при жёстких пиксельных координатах
 * центр экрана оказывался в другом месте — LOD считал дистанции
 * от неверной точки и всегда возвращал FULL.
 */
@Composable
internal fun ShipLodBenchmark(
    ships: List<BenchmarkShip>,
    useLod: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        // Корабли приходят в долях экрана — переводим в пиксели здесь,
        // где фактический размер канваса уже известен.
        val px = ships.map { BenchmarkShip(it.id, it.x * w, it.y * h) }
        var culled = 0
        var drawn = 0
        px.forEach { ship ->
            val onScreen = isVisibleOnScreen(ship.x, ship.y, w, h)
            if (!onScreen) {
                culled++
                return@forEach
            }
            drawn++

            val lod = if (useLod) {
                lodFor(ship.x, ship.y, w, h, playerShipId = "", shipId = ship.id)
            } else {
                ShipLod.FULL
            }

            when (lod) {
                ShipLod.FULL -> drawFullShip(ship)
                ShipLod.SPRITE -> drawSpriteShip(ship)
                ShipLod.DOT -> drawDotShip(ship)
            }
        }
        System.err.println("[BENCH] viewport=${w}x${h} drawn=$drawn culled=$culled useLod=$useLod")
    }
}

/** Корабль в бенчмарке: позиция на экране и цвет. */
internal data class BenchmarkShip(val id: String, val x: Float, val y: Float)

/**
 * Полный рендер: 16 операций, как у настоящего корабля с эффектами.
 *
 * Число операций взято с реального кода: спрайт (1) + тень (3 слоя) +
 * контровой свет (4 копии) + шлейф (8 частиц).
 */
private fun DrawScope.drawFullShip(ship: BenchmarkShip) {
    val c = Offset(ship.x, ship.y)
    repeat(3) { i ->
        drawCircle(
            color = Color.Black.copy(alpha = 0.12f),
            radius = 9f + i,
            center = Offset(c.x + 2f, c.y + 3f + i),
        )
    }
    repeat(4) { i ->
        val o = when (i) {
            0 -> Offset(-1f, 0f)
            1 -> Offset(1f, 0f)
            2 -> Offset(0f, -1f)
            else -> Offset(0f, 1f)
        }
        drawCircle(Color(0xFF3FD8FF).copy(alpha = 0.18f), radius = 8f, center = c + o)
    }
    drawCircle(Color(0xFFB0C4DE), radius = 8f, center = c)
    repeat(8) { i ->
        drawCircle(
            color = Color(0xFFFFA726).copy(alpha = 0.5f - i * 0.05f),
            radius = 2f,
            center = Offset(c.x - 10f - i * 2f, c.y),
        )
    }
}

/** Средний уровень: один спрайт. */
private fun DrawScope.drawSpriteShip(ship: BenchmarkShip) {
    drawCircle(Color(0xFFB0C4DE), radius = 8f, center = Offset(ship.x, ship.y))
}

/** Дальний уровень: точка. */
private fun DrawScope.drawDotShip(ship: BenchmarkShip) {
    drawCircle(Color(0xFF4FC3F7), radius = 1.5f, center = Offset(ship.x, ship.y))
}

/**
 * Рендер настоящего спрайта — для проверки, что путь с картинкой
 * не радикально дороже примитивов.
 *
 * Отдельная функция, чтобы бенчмарк примитивов и бенчмарк спрайтов
 * можно было сравнивать напрямую.
 */
internal fun DrawScope.drawBenchmarkSprite(
    image: ImageBitmap,
    center: Offset,
    sizePx: Int,
    alpha: Float = 1f,
) {
    drawImage(
        image = image,
        dstOffset = IntOffset(
            (center.x - sizePx / 2f).toInt(),
            (center.y - sizePx / 2f).toInt(),
        ),
        dstSize = IntSize(sizePx, sizePx),
        alpha = alpha,
    )
}

/** Размер подложки бенчмарка: типичный размер окна игры. */
internal val BENCHMARK_VIEWPORT = Size(1280f, 720f)
