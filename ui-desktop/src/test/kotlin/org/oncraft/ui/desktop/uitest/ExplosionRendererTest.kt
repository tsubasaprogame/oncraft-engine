package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.oncraft.ui.desktop.render.ExplosionAssets
import org.oncraft.ui.desktop.render.ExplosionInstance
import org.oncraft.ui.desktop.render.ExplosionTiming
import org.oncraft.ui.desktop.render.SpriteSheet
import org.oncraft.ui.desktop.render.drawExplosion
import org.oncraft.ui.desktop.render.isFinished
import org.oncraft.ui.desktop.render.loadExplosionSheet
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Взрыв: 64 кадра, исчезновение по времени, обязательный fallback.
 *
 * Главное требование — анимация **детерминирована**: кадр зависит только
 * от тика, поэтому реплей покажет тот же взрыв.
 */
class ExplosionRendererTest {

    /** Лист 8×8, где каждый кадр залит своим оттенком — так видна смена. */
    private fun sheet(): SpriteSheet {
        val size = 128 * 8
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                val idx = row * 8 + col
                g.color = java.awt.Color((idx * 4) % 256, 120, 200 - (idx * 3) % 200)
                g.fillRect(col * 128, row * 128, 128, 128)
            }
        }
        g.dispose()
        return SpriteSheet(img.toComposeImageBitmap(), ExplosionAssets.COLUMNS, ExplosionAssets.ROWS)
    }

    private fun renderAt(tick: Long, withSheet: Boolean): IntArray {
        val s = if (withSheet) sheet() else null
        val explosion = ExplosionInstance(
            id = "e1",
            x = 100f,
            y = 100f,
            startTick = 0L,
            sizePx = 80f,
        )
        val scene = ImageComposeScene(width = 200, height = 200, density = Density(1f))
        scene.setContent {
            Canvas(Modifier.size(200.dp)) {
                drawExplosion(explosion, tick, s)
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
        val bytes = bmp.readPixels() ?: error("readPixels null")
        return IntArray(bytes.size / 4) { i ->
            val b = bytes[i * 4].toInt() and 0xFF
            val g2 = bytes[i * 4 + 1].toInt() and 0xFF
            val r = bytes[i * 4 + 2].toInt() and 0xFF
            val a = bytes[i * 4 + 3].toInt() and 0xFF
            (a shl 24) or (r shl 16) or (g2 shl 8) or b
        }
    }

    @Test
    fun `explosion finishes after its lifetime`() {
        val e = ExplosionInstance("e", 0f, 0f, startTick = 10L, sizePx = 40f)
        assertFalse(e.isFinished(10L))
        assertFalse(e.isFinished(10L + ExplosionTiming.TOTAL_TICKS - 1))
        assertTrue(e.isFinished(10L + ExplosionTiming.TOTAL_TICKS))
    }

    @Test
    fun `frames differ during the animation`() {
        val early = renderAt(2L, withSheet = true)
        val later = renderAt(20L, withSheet = true)
        val diff = early.indices.count { early[it] != later[it] }
        assertTrue(diff > 500, "кадры взрыва не меняются: различий $diff")
    }

    @Test
    fun `same tick gives the same frame`() {
        val a = renderAt(7L, withSheet = true)
        val b = renderAt(7L, withSheet = true)
        assertEquals(0, a.indices.count { a[it] != b[it] }, "взрыв не детерминирован")
    }

    @Test
    fun `fallback draws something when the sheet is missing`() {
        val px = renderAt(5L, withSheet = false)
        val lit = px.count { ((it ushr 24) and 0xFF) > 20 }
        assertTrue(lit > 200, "без спрайта взрыв не нарисован: $lit пикселей")
    }

    @Test
    fun `fallback fades out over time`() {
        val early = renderAt(1L, withSheet = false).count { ((it ushr 24) and 0xFF) > 20 }
        val late = renderAt(ExplosionTiming.TOTAL_TICKS - 2L, withSheet = false)
            .count { ((it ushr 24) and 0xFF) > 20 }
        assertTrue(early > 0 && late < early, "заглушка не затухает: $early -> $late")
    }

    @Test
    fun `finished explosion draws nothing`() {
        val px = renderAt(ExplosionTiming.TOTAL_TICKS + 5L, withSheet = true)
        val lit = px.count { ((it ushr 24) and 0xFF) > 20 }
        assertEquals(0, lit, "взрыв рисуется после завершения: $lit пикселей")
    }

    @Test
    fun `loader returns null for a missing asset`() {
        assertNull(loadExplosionSheet { null })
    }

    @Test
    fun `loader rejects a sheet that does not match the declared grid`() {
        // Крошечная картинка с сеткой 8x8: кадр получится 1x1, но остаток
        // от деления покажет, что сетка не та.
        val img = BufferedImage(37, 37, BufferedImage.TYPE_INT_ARGB)
        val bad = loadExplosionSheet { img.toComposeImageBitmap() }
        assertNull(bad, "неверная сетка должна отвергаться")
    }

    @Test
    fun `real boom asset matches the declared 8x8 grid`() {
        val real = loadExplosionSheet { path ->
            // Тест запускается с CWD модуля, а не корня проекта,
            // поэтому ищем от корня репозитория вверх.
            val candidates = listOf(
                java.io.File("content/assets", path),
                java.io.File("../content/assets", path),
            )
            val f = candidates.firstOrNull { it.exists() }
            if (f == null) {
                null
            } else {
                org.jetbrains.skia.Image.makeFromEncoded(f.readBytes()).toComposeImageBitmap()
            }
        }
        assertNotNull(real, "boom.png не найден или не делится на 8x8")
        assertEquals(128, real.frameWidth)
        assertEquals(128, real.frameHeight)
        assertEquals(64, real.totalFrames)
    }
}
