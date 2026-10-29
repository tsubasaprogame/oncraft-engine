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
import org.oncraft.ui.desktop.render.MIN_BANK_FOR_SPLIT
import org.oncraft.ui.desktop.render.MAX_ELONGATION
import org.oncraft.ui.desktop.render.drawShipSplitSquash
import org.oncraft.ui.desktop.render.elongationForSpeed
import org.oncraft.ui.desktop.render.squashForBank
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Псевдо-3D крен: половина спрайта сжимается, вторая остаётся.
 *
 * Три требования:
 * 1. при нулевом крене корабль выглядит **целым**, без шва по центру;
 * 2. крен влево и вправо дают разные картинки (иначе эффект не работает);
 * 3. сжатие монотонно растёт с креном.
 */
class SplitSquashTest {

    private val w = 64
    private val h = 64

    /** Корабль-«стрелка»: непрозрачный корпус, чтобы шов был заметен. */
    private fun shipSprite(): ImageBitmap {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(200, 220, 240)
        g.fillRect(8, 24, 48, 16)   // корпус
        g.fillRect(28, 8, 8, 48)    // «кабина»
        g.dispose()
        return img.toComposeImageBitmap()
    }

    /** Рендер в пиксели через Compose-сцену. */
    private fun render(bank: Float, split: Boolean): IntArray {
        val sprite = shipSprite()
        val scene = ImageComposeScene(width = 128, height = 128, density = Density(1f))
        scene.setContent {
            Canvas(Modifier.size(128.dp)) {
                if (split) {
                    drawShipSplitSquash(
                        image = sprite,
                        center = Offset(64f, 64f),
                        dstSize = Size(64f, 64f),
                        bankDegrees = bank,
                        headingDegrees = 0f,
                    )
                } else {
                    // Эталон: целый спрайт, без разбиения.
                    drawImage(
                        image = sprite,
                        srcOffset = androidx.compose.ui.unit.IntOffset(0, 0),
                        srcSize = androidx.compose.ui.unit.IntSize(sprite.width, sprite.height),
                        dstOffset = androidx.compose.ui.unit.IntOffset(32, 32),
                        dstSize = androidx.compose.ui.unit.IntSize(64, 64),
                    )
                }
            }
        }
        val skia = scene.render()
        scene.close()
        val info = org.jetbrains.skia.ImageInfo(
            width = skia.width,
            height = skia.height,
            colorType = org.jetbrains.skia.ColorType.BGRA_8888,
            alphaType = org.jetbrains.skia.ColorAlphaType.UNPREMUL,
        )
        val bmp = org.jetbrains.skia.Bitmap().apply { allocPixels(info) }
        skia.readPixels(bmp, 0, 0)
        val bytes = bmp.readPixels() ?: error("readPixels вернул null")
        // По 4 байта на пиксель, порядок BGRA: собираем в ARGB int.
        return IntArray(bytes.size / 4) { i ->
            val b = bytes[i * 4].toInt() and 0xFF
            val g = bytes[i * 4 + 1].toInt() and 0xFF
            val r = bytes[i * 4 + 2].toInt() and 0xFF
            val a = bytes[i * 4 + 3].toInt() and 0xFF
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun differ(a: IntArray, b: IntArray): Int =
        a.indices.count { a[it] != b[it] }

    @Test
    fun `squash grows monotonically with bank`() {
        assertEquals(1f, squashForBank(0f), 1e-4f)
        val mid = squashForBank(8f, maxBankDegrees = 16f)
        val full = squashForBank(16f, maxBankDegrees = 16f)
        assertTrue(mid < 1f && mid > full, "сжатие не растёт с креном: $mid")
        assertEquals(0.75f, full, 1e-4f)
    }

    @Test
    fun `no seam at zero bank`() {
        val reference = render(0f, split = false)
        val zeroBank = render(0f, split = true)
        val diff = differ(reference, zeroBank)
        // При крене ниже порога рисуется целый спрайт, поэтому картинки
        // должны совпасть полностью. Допускаем пару пикселей на округление.
        assertTrue(
            diff <= 4,
            "при нулевом крене виден шов: различий $diff пикселей",
        )
    }

    @Test
    fun `below threshold bank also renders whole`() {
        val reference = render(0f, split = false)
        val tinyBank = render(MIN_BANK_FOR_SPLIT * 0.5f, split = true)
        val diff = differ(reference, tinyBank)
        assertTrue(diff <= 4, "минимальный крен даёт шов: различий $diff")
    }

    @Test
    fun `left and right bank look different`() {
        val right = render(15f, split = true)
        val left = render(-15f, split = true)
        val diff = differ(right, left)
        assertTrue(
            diff > 300,
            "крен влево и вправо дают одинаковую картинку: различий $diff",
        )
    }

    @Test
    fun `banked ship differs from straight flight`() {
        val straight = render(0f, split = true)
        val banked = render(15f, split = true)
        val diff = differ(straight, banked)
        assertTrue(diff > 300, "крен не меняет картинку: различий $diff")
    }

    @Test
    fun `squashed half is darker than the near half`() {
        // Сравниваем СРЕДНЮЮ яркость на пиксель, а не сумму: сжатая
        // половина занимает меньше пикселей, и сумма всегда проигрывает
        // независимо от градиента.
        val px = render(16f, split = true)
        var leftSum = 0L
        var leftCount = 0
        var rightSum = 0L
        var rightCount = 0
        for (y in 0 until 128) {
            for (x in 0 until 128) {
                val i = y * 128 + x
                val a = (px[i] ushr 24) and 0xFF
                if (a < 20) continue
                val lum = ((px[i] ushr 16) and 0xFF) +
                    ((px[i] ushr 8) and 0xFF) +
                    (px[i] and 0xFF)
                if (x < 64) {
                    leftSum += lum
                    leftCount++
                } else {
                    rightSum += lum
                    rightCount++
                }
            }
        }
        assertTrue(leftCount > 0 && rightCount > 0, "половины не отрисованы")
        val leftAvg = leftSum.toDouble() / leftCount
        val rightAvg = rightSum.toDouble() / rightCount
        assertTrue(
            rightAvg < leftAvg,
            "уходящая половина не темнее: left avg=$leftAvg, right avg=$rightAvg",
        )
    }

    @Test
    fun `huge bank does not blow up the frame`() {
        val px = render(90f, split = true)
        val drawn = px.count { ((it ushr 24) and 0xFF) > 20 }
        assertTrue(drawn > 100, "при экстремальном крене спрайт пропал: $drawn")
        // Защита от «разрыва»: картинка не должна разрастаться на весь кадр.
        assertTrue(drawn < 128 * 128 / 2, "спрайт раздулся: $drawn пикселей")
        assertTrue(abs(squashForBank(90f) - 0.75f) < 1e-4f)
    }

    @Test
    fun `standing ship is not stretched`() {
        assertEquals(1f, elongationForSpeed(speed = 0f, maxSpeed = 100f))
    }

    @Test
    fun `full speed gives max elongation`() {
        assertTrue(abs(elongationForSpeed(100f, 100f) - MAX_ELONGATION) < 1e-4f)
    }

    @Test
    fun `elongation is monotonic in speed`() {
        val low = elongationForSpeed(25f, 100f)
        val high = elongationForSpeed(75f, 100f)
        assertTrue(low > 1f, "на четверти газа уже есть растяжение")
        assertTrue(high > low, "больше газа — больше растяжение")
        assertTrue(high < MAX_ELONGATION, "но меньше максимума")
    }

    @Test
    fun `over speed and zero max do not break the sprite`() {
        // Свыше максимума — зажимаем на MAX_ELONGATION, а не растягиваем бесконечно.
        assertTrue(abs(elongationForSpeed(500f, 100f) - MAX_ELONGATION) < 1e-4f)
        // Нулевой максимум — не делим на ноль, возвращаем норму.
        assertEquals(1f, elongationForSpeed(10f, 0f))
    }
}
