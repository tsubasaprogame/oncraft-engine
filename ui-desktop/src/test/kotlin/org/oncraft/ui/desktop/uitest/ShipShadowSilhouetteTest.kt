package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.oncraft.ui.desktop.render.drawShipShadow
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import kotlin.test.assertTrue

/**
 * Тень корабля должна повторять **силуэт**, а не быть эллипсом.
 *
 * Проверка на разнице форм: тень от спрайта-«креста» и от сплошного блока
 * должна давать разное число закрашенных пикселей. Эллипс дал бы
 * одинаковое — он не зависит от картинки.
 */
class ShipShadowSilhouetteTest {

    private val w = 64
    private val h = 64

    /** Крест: горизонталь + вертикаль. */
    private fun crossSprite(): ImageBitmap {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, h / 2 - h / 8, w, h / 4)
        g.fillRect(w / 2 - w / 8, 0, w / 4, h)
        g.dispose()
        return img.toComposeImageBitmap()
    }

    /** Сплошной блок. */
    private fun blockSprite(): ImageBitmap {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(w / 8, h / 3, w * 3 / 4, h / 3)
        g.dispose()
        return img.toComposeImageBitmap()
    }

    private fun shadowMask(sprite: ImageBitmap): BooleanArray {
        val scene = ImageComposeScene(width = 200, height = 200, density = Density(1f))
        scene.setContent {
            Canvas(Modifier.size(200.dp)) {
                drawShipShadow(
                    image = sprite,
                    offset = Offset(50f, 50f),
                    dstSize = Size(100f, 100f),
                )
            }
        }
        val skiaImage = scene.render()
        scene.close()
        // Skia Image → пиксели: Bitmap через `peekPixels` аналога нет,
        // поэтому читаем через `readPixels` в Pixmap.
        val info = org.jetbrains.skia.ImageInfo(
            width = skiaImage.width,
            height = skiaImage.height,
            colorType = org.jetbrains.skia.ColorType.BGRA_8888,
            alphaType = org.jetbrains.skia.ColorAlphaType.UNPREMUL,
        )
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(info) }
        skiaImage.readPixels(bitmap, 0, 0)
        val bytes = bitmap.readPixels() ?: error("readPixels вернул null")
        // По 4 байта на пиксель, порядок BGRA: альфа — четвёртый байт.
        return BooleanArray(bytes.size / 4) { i -> (bytes[i * 4 + 3].toInt() and 0xFF) > 20 }
    }

    @Test
    fun `shadow follows the sprite silhouette, not an oval`() {
        val cross = shadowMask(crossSprite())
        val block = shadowMask(blockSprite())

        val crossCount = cross.count { it }
        val blockCount = block.count { it }

        assertTrue(crossCount > 300, "тень не нарисована: $crossCount пикселей")
        val diff = kotlin.math.abs(crossCount - blockCount)
        assertTrue(
            diff > crossCount / 10,
            "тень не зависит от силуэта: крест=$crossCount, блок=$blockCount",
        )
    }

    @Test
    fun `shadow is offset down-right from the sprite`() {
        val mask = shadowMask(crossSprite())
        var sumX = 0L
        var sumY = 0L
        var n = 0
        for (i in mask.indices) {
            if (mask[i]) {
                sumX += i % 200
                sumY += i / 200
                n++
            }
        }
        assertTrue(n > 0, "тень не нарисована")
        val cx = sumX.toDouble() / n
        val cy = sumY.toDouble() / n
        // Спрайт занимает 50..150, центр — 100.
        assertTrue(cx > 100.0, "тень не смещена вправо: cx=$cx")
        assertTrue(cy > 100.0, "тень не смещена вниз: cy=$cy")
    }
}
