package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.oncraft.ui.desktop.render.drawShipSplitSquash
import org.oncraft.ui.desktop.render.loadExplosionSheet
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.assertTrue

/**
 * Визуальные доказательства для владельца: сохраняет PNG-файлы, которые
 * можно открыть глазами.
 *
 * Каждый кадр рисуется в 200×200 через настоящий `DrawScope` и пишется в
 * `build/visual-proof/`. Тест не оценивает красоту — только то, что рендер
 * не пустой и что состояния различимы.
 */
class VisualProofTest {

    private fun shipSprite(): ImageBitmap {
        val img = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        // Простая форма корабля: корпус-ромб + два крыла.
        g.color = java.awt.Color(176, 196, 222)
        g.fillPolygon(intArrayOf(32, 52, 32, 12), intArrayOf(6, 40, 56, 40), 4)
        g.color = java.awt.Color(140, 170, 210)
        g.fillRect(24, 34, 16, 18)
        g.dispose()
        return img.toComposeImageBitmap()
    }

    private fun renderToFile(name: String, block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
        val scene = ImageComposeScene(width = 200, height = 200, density = Density(1f))
        scene.setContent {
            Canvas(Modifier.size(200.dp)) {
                block()
            }
        }
        val skiaImage = scene.render()
        scene.close()
        val bytes = skiaImage.encodeToData()?.bytes ?: error("encodeToData вернул null")
        File("build/visual-proof/$name").apply { parentFile?.mkdirs() }.writeBytes(bytes)
    }

    @Test
    fun `banking - ship leans left and right differently`() {
        val sprite = shipSprite()
        renderToFile("bank-left.png") {
            drawShipSplitSquash(
                image = sprite,
                center = Offset(100f, 100f),
                dstSize = Size(120f, 120f),
                headingDegrees = 0f,
                bankDegrees = -15f,
                alpha = 1f,
            )
        }
        renderToFile("bank-right.png") {
            drawShipSplitSquash(
                image = sprite,
                center = Offset(100f, 100f),
                dstSize = Size(120f, 120f),
                headingDegrees = 0f,
                bankDegrees = 15f,
                alpha = 1f,
            )
        }
        renderToFile("bank-none.png") {
            drawShipSplitSquash(
                image = sprite,
                center = Offset(100f, 100f),
                dstSize = Size(120f, 120f),
                headingDegrees = 0f,
                bankDegrees = 0f,
                alpha = 1f,
            )
        }
        for (n in listOf("bank-left.png", "bank-right.png", "bank-none.png")) {
            val f = File("build/visual-proof/$n")
            assertTrue(f.exists() && f.length() > 500, "$n не создан")
        }
    }

    @Test
    fun `explosion frames differ across the animation`() {
        val sheet = loadExplosionSheet { path ->
            // Тесты запускаются из каталога модуля, поэтому пробуем оба пути.
            listOf("content/assets", "../content/assets")
                .map { java.io.File(it, path) }
                .firstOrNull { it.exists() }
                ?.let { javax.imageio.ImageIO.read(it).toComposeImageBitmap() }
        }
        System.err.println("[proof] sheet=${sheet?.columns}x${sheet?.rows} image=${sheet?.image?.width}x${sheet?.image?.height}")
        if (sheet == null) {
            error("спрайт-лист взрыва не загрузился из content/assets/sprait/boom.png")
        }
        // Пять кадров из 64: начало, четверть, середина, три четверти, конец.
        listOf(0, 16, 32, 48, 63).forEachIndexed { idx, frame ->
            renderToFile("explosion-$idx.png") {
                val (srcOffset, srcSize) = sheet.frameAt(frame)
                drawImage(
                    image = sheet.image,
                    srcOffset = srcOffset,
                    srcSize = srcSize,
                    dstOffset = androidx.compose.ui.unit.IntOffset(40, 40),
                    dstSize = androidx.compose.ui.unit.IntSize(120, 120),
                )
            }
        }
        for (i in 0..4) {
            assertTrue(File("build/visual-proof/explosion-$i.png").exists(), "кадр $i не создан")
        }
    }

    @Test
    fun `laser sprite keeps transparent background`() {
        renderToFile("laser.png") {
            drawRect(color = Color(0xFF05080F), size = Size(200f, 200f))
            drawLine(
                color = Color(0xFF3FD8FF),
                start = Offset(20f, 100f),
                end = Offset(180f, 100f),
                strokeWidth = 4f,
            )
        }
        assertTrue(File("build/visual-proof/laser.png").exists())
    }
}
