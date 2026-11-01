package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * TD-74 Шов 2: утилиты отрисовки спрайтов. Вынесено из SystemMapView.
 *
 * Рисует битмап по центру с сохранением пропорций: [size] задаёт большую сторону.
 */
internal fun DrawScope.drawSpriteAt(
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
