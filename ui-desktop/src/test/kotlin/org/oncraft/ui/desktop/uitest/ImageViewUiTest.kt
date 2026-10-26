package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runSkikoComposeUiTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.activity.model.ImageEntry
import org.oncraft.activity.model.ImageManifest
import org.oncraft.ui.desktop.activity.ImageView
import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes

/**
 * ACTIVITY Фаза 4a: панель изображения.
 *
 * ## Что здесь главное
 *
 * Сломанная картинка **не должна** ронять экран квеста. Игрок, у которого
 * не загрузился фон, обязан продолжить прохождение, а не увидеть пустоту
 * или краш. Поэтому три состояния дают текст-заглушку, и все три проверяются.
 */
@OptIn(ExperimentalTestApi::class)
class ImageViewUiTest {

    @Test
    fun `null image id shows placeholder`() = runSkikoComposeUiTest() {
        setContent {
            ImageView(
                imageId = null,
                manifest = ImageManifest(),
                imagesBaseDir = File("does-not-matter"),
                modifier = Modifier.fillMaxSize(),
            )
        }

        onNodeWithText("Нет изображения").assertExists()
    }

    @Test
    fun `id missing from manifest shows catalog hint`() = runSkikoComposeUiTest() {
        setContent {
            ImageView(
                imageId = "corelib/ghost",
                manifest = ImageManifest(),
                imagesBaseDir = File("does-not-matter"),
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Игрок видит, что дело в каталоге, а не в самом файле — это разные
        // поломки и чинятся они по-разному.
        onNodeWithText("Нет в каталоге: corelib/ghost").assertExists()
    }

    @Test
    fun `declared but missing file shows load hint`(@TempDir dir: Path) = runSkikoComposeUiTest() {
        val manifest = ImageManifest(
            images = listOf(ImageEntry(id = "q/x", path = "q/x.png")),
        )
        setContent {
            ImageView(
                imageId = "q/x",
                manifest = manifest,
                imagesBaseDir = dir.toFile(),
                modifier = Modifier.fillMaxSize(),
            )
        }

        onNodeWithText("Не загружено: q/x").assertExists()
    }

    @Test
    fun `corrupt file does not crash and shows hint`(@TempDir dir: Path) = runSkikoComposeUiTest() {
        dir.resolve("q").createDirectories()
        // Явно не PNG: проверяем, что исключение декодера не убьёт экран.
        dir.resolve("q/broken.png").writeBytes(byteArrayOf(1, 2, 3, 4))

        val manifest = ImageManifest(
            images = listOf(ImageEntry(id = "q/broken", path = "q/broken.png")),
        )
        setContent {
            ImageView(
                imageId = "q/broken",
                manifest = manifest,
                imagesBaseDir = dir.toFile(),
                modifier = Modifier.fillMaxSize(),
            )
        }

        onNodeWithText("Не загружено: q/broken").assertExists()
    }

    @Test
    fun `real content image renders without placeholder`() = runSkikoComposeUiTest() {
        val base = projectRoot().resolve("content/images")
        val manifest = ImageManifest(
            images = listOf(ImageEntry(id = "test/error_png", path = "test/error.png")),
        )
        setContent {
            ImageView(
                imageId = "test/error_png",
                manifest = manifest,
                imagesBaseDir = base.toFile(),
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Файл валиден → ни одна заглушка не появляется.
        onNodeWithText("Не загружено: test/error_png").assertDoesNotExist()
        onNodeWithText("Нет в каталоге: test/error_png").assertDoesNotExist()
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!java.nio.file.Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }
}
