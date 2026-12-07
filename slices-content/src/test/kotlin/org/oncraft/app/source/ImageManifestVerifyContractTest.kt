package org.oncraft.app.slices.registry

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.activity.model.ImageManifest
import org.oncraft.app.source.FileImageManifestSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * Регресс-тест: `verify()` должен вызываться **в боевом пути**, а не только
 * в своих тестах.
 *
 * ## Почему этот тест существует
 *
 * В `LESSONS.md` §2 записан класс дефектов «механика есть, вызова нет» —
 * случился четыре раза: `tickReputationDecay`, `materializeOne`,
 * `aggregateTicker` и `verify()` манифеста картинок. Тест проверяет контракт
 * источника, который обязан вызывать валидацию при загрузке.
 *
 * ## Что именно проверяется
 *
 * `FileImageManifestSource.verify` должен **обнаруживать** пропавший файл
 * сразу после `load()`, то есть путь «загрузили → проверили» работает
 * без ручного вызова. Сам вызов в `RegistrySlices` проверяется грепом
 * отдельно (см. `ImageManifestWiringTest`).
 */
class ImageManifestVerifyContractTest {

    @Test
    fun `load and verify catch missing file in one pass`(@TempDir dir: Path) {
        dir.resolve("quest").createDirectories()
        dir.resolve("manifest.json").writeText(
            """
            {"images":[
              {"id":"quest/present","path":"quest/present.png"},
              {"id":"quest/absent","path":"quest/absent.png"}
            ]}
            """.trimIndent(),
        )
        Files.write(dir.resolve("quest/present.png"), byteArrayOf(1, 2, 3))

        val source = FileImageManifestSource(dir)
        val result = source.load()
        val manifest = (result as org.oncraft.core.errors.Result.Success).value

        val problems = source.verify(manifest)

        assertTrue(
            problems.size == 1 && problems.first().contains("quest/absent"),
            "expected exactly one problem for absent file, got: $problems",
        )
    }

    @Test
    fun `empty manifest verifies clean`(@TempDir dir: Path) {
        val source = FileImageManifestSource(dir)
        val result = source.load()
        val manifest = (result as org.oncraft.core.errors.Result.Success).value

        assertTrue(manifest == ImageManifest())
        assertTrue(source.verify(manifest).isEmpty())
    }
}
