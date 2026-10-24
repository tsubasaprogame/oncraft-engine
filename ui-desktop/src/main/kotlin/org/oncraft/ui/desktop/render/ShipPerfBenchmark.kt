package org.oncraft.ui.desktop.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Стенд для замеров отрисовки кораблей.
 *
 * ## Зачем отдельный экран, а не замер боевой карты
 *
 * `SystemMapView` тянет за собой камеру, интерполяцию, бой, лут и HUD —
 * замерить там чистую стоимость отрисовки корабля невозможно, шум
 * съест результат. Здесь рисуется ровно то, что нужно сравнить:
 * спрайт с поворотом и качкой, со всеми эффектами и без них.
 *
 * ## Почему сетка, а не сваленные в кучу
 *
 * Сетка даёт равномерное покрытие кадра. Случайное расположение меняло
 * бы количество перекрывающихся пикселей от прогона к прогону, и замеры
 * плыли бы вместе с ними.
 *
 * НЕ подключён к навигации: это инструмент, а не игровой экран.
 */
@Composable
internal fun ShipBenchmarkScreen(
    count: Int,
    effects: Boolean,
    modifier: Modifier = Modifier,
    image: androidx.compose.ui.graphics.ImageBitmap? = remember { AssetLoader.load("ships/hull_mk1.png") },
) {
    val shipCount = count.coerceIn(1, 2000)

    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val sprite = image ?: return@Canvas
            drawRect(Color(0xFF05080F))

            // Сетка максимально квадратная: при 24 кораблях получается 6×4,
            // при 500 — 23×22. Так плотность на кадр одинакова.
            val cols = ceil(sqrt(shipCount.toFloat())).toInt().coerceAtLeast(1)
            val rows = ceil(shipCount.toFloat() / cols).toInt()

            val cellW = size.width / cols
            val cellH = size.height / rows
            val shipW = (cellW * 0.55f).coerceAtLeast(4f)
            val aspect = sprite.width.toFloat() / sprite.height.toFloat()
            val drawW = if (aspect >= 1f) shipW else shipW * aspect
            val drawH = if (aspect >= 1f) shipW / aspect else shipW

            val inset = Offset((cellW - drawW) / 2f, (cellH - drawH) / 2f)

            for (i in 0 until shipCount) {
                val col = i % cols
                val row = i / cols
                val cx = col * cellW + inset.x
                val cy = row * cellH + inset.y

                // Наклон и качка выводятся из индекса — детерминированно,
                // иначе два прогона замера дали бы разные картинки.
                val heading = (i * 37 % 360).toFloat()
                val bob = kotlin.math.sin(i * 0.7f) * 2f
                val intensity = 0.35f + (i % 5) * 0.12f

                val (backX, backY) = exhaustDirection(Math.toRadians(heading.toDouble()))
                // Сопло — у кормы спрайта, на 40% высоты от центра.
                val nozzle = Offset(
                    cx + drawW / 2f + backX * drawW * 0.30f,
                    cy + drawH / 2f + bob + backY * drawH * 0.30f,
                )

                rotate(degrees = heading, pivot = Offset(cx + drawW / 2f, cy + drawH / 2f + bob)) {
                    drawShipWithEffects(
                        image = sprite,
                        offset = Offset(cx, cy + bob),
                        dstSize = Size(drawW, drawH),
                        rimColor = Color(0xFF3FD8FF),
                        effects = effects,
                        exhaustOrigin = nozzle,
                        exhaustDirX = backX,
                        exhaustDirY = backY,
                        intensity = intensity,
                        tickPhase = i * 0.4f,
                        scale = (drawW / 40f).coerceIn(0.4f, 2.5f),
                    )
                }
            }
        }
    }
}
