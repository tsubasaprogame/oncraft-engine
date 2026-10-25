package org.oncraft.ui.desktop.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.atan2

/**
 * Лазерный выстрел спрайтом.
 *
 * ## Почему `BlendMode.Plus`
 *
 * Спрайты Kenney нарисованы как яркое ядро на **чёрном** фоне, а не с
 * прозрачностью. При обычном `SrcOver` вокруг луча был бы чёрный
 * прямоугольник. `Plus` складывает цвета: чёрный (0,0,0) не добавляет
 * ничего и становится прозрачным, а сам луч складывается с фоном —
 * получается свечение.
 *
 * ## Ориентация
 *
 * Спрайт лазера вытянут по вертикали (`laserBlue01.png` — 9×54),
 * поэтому его нужно повернуть на направление полёта. `atan2` даёт угол
 * в радианах; +90°, потому что «вверх» на картинке — это `-Y` экрана.
 */

/** Имя ассета лазера — вынесено, чтобы тесты не расходились с кодом. */
internal object LaserAssets {
    const val PATH = "kenney_space-shooter-remastered/PNG/Lasers/laserBlue01.png"
}

/**
 * Рисует лазер от `from` до `to`.
 *
 * @param sprite спрайт луча; при `null` рисуется линия — выстрел не
 *   должен исчезать из-за отсутствия ассета
 * @param thickness толщина в пикселях экрана
 */
internal fun DrawScope.drawLaser(
    from: Offset,
    to: Offset,
    sprite: ImageBitmap?,
    thickness: Float = 6f,
    alpha: Float = 1f,
) {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val length = kotlin.math.sqrt(dx * dx + dy * dy)
    if (length < 0.5f) return

    if (sprite == null) {
        // Fallback: обычная линия. Важнее показать выстрел, чем остаться
        // без него из-за переименованного файла.
        drawLine(
            color = Color(0xFF3FD8FF).copy(alpha = alpha),
            start = from,
            end = to,
            strokeWidth = thickness * 0.5f,
        )
        return
    }

    val angleRad = atan2(dy, dx)
    val angleDeg = Math.toDegrees(angleRad.toDouble()).toFloat() + 90f
    val w = thickness
    val h = length
    val cx = (from.x + to.x) / 2f
    val cy = (from.y + to.y) / 2f

    // Поворот вокруг центра луча + блендинг Plus: чёрный фон спрайта
    // не добавляет света и становится прозрачным, а сам луч светится.
    rotate(degrees = angleDeg, pivot = Offset(cx, cy)) {
        drawIntoCanvas { canvas ->
            val paint = Paint().apply {
                this.alpha = alpha
                blendMode = BlendMode.Plus
            }
            val native = paint.asFrameworkPaint()
            canvas.nativeCanvas.saveLayer(
                org.jetbrains.skia.Rect.makeXYWH(cx - w / 2f, cy - h / 2f, w, h),
                native,
            )
            drawImage(
                image = sprite,
                dstOffset = IntOffset((cx - w / 2f).toInt(), (cy - h / 2f).toInt()),
                dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
                alpha = alpha,
                blendMode = BlendMode.Plus,
            )
            canvas.nativeCanvas.restore()
        }
    }
}

/** Направление от стрелка к цели в экранных координатах. */
internal fun laserDirection(from: Offset, to: Offset): Pair<Float, Float> {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = kotlin.math.sqrt(dx * dx + dy * dy)
    if (len < 0.001f) return 0f to 0f
    return dx / len to dy / len
}
