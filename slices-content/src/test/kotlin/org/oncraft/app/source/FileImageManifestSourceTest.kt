package org.oncraft.app.source

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * ACTIVITY Фаза 4a: каталог картинок.
 *
 * Проверяем три вещи, которые ломаются молча:
 * 1. Отсутствующий манифест — не ошибка (квест работает без картинок).
 * 2. Битый манифест — ошибка (иначе все ссылки тихо мертвы).
 * 3. Путь, выходящий за `content/images`, — отказ (иначе `../../secret` читается).
 */
class FileImageManifestSourceTest {

    @Test
    fun `missing manifest is not an error`(@TempDir dir: Path) {
        val result = FileImageManifestSource(dir).load()

        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val manifest = (result as org.oncraft.core.errors.Result.Success).value
        assertTrue(manifest.images.isEmpty())
    }

    @Test
    fun `broken json is a failure not an empty catalog`(@TempDir dir: Path) {
        dir.resolve("manifest.json").writeText("{ not valid json")

        val result = FileImageManifestSource(dir).load()

        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }

    @Test
    fun `manifest parses entries`(@TempDir dir: Path) {
        dir.resolve("manifest.json").writeText(
            """
            {"images":[{"id":"q/a","path":"q/a.png","width":10,"height":20}]}
            """.trimIndent(),
        )

        val result = FileImageManifestSource(dir).load()

        val manifest = (result as org.oncraft.core.errors.Result.Success).value
        val entry = manifest.find("q/a")
        assertNotNull(entry)
        assertEquals("q/a.png", entry!!.path)
        assertEquals(10, entry.width)
        assertEquals(20, entry.height)
    }

    @Test
    fun `verify reports missing file`(@TempDir dir: Path) {
        val source = FileImageManifestSource(dir)
        val manifest = loadInline(
            source,
            dir,
            """
            {"images":[{"id":"q/missing","path":"q/missing.png"}]}
            """.trimIndent(),
        )

        val problems = source.verify(manifest)

        assertEquals(1, problems.size)
        assertTrue(problems.first().contains("missing file"))
    }

    @Test
    fun `verify passes when file exists`(@TempDir dir: Path) {
        dir.resolve("q").createDirectories()
        Files.write(dir.resolve("q/ok.png"), byteArrayOf(1, 2, 3))
        val source = FileImageManifestSource(dir)
        val manifest = loadInline(
            source,
            dir,
            """
            {"images":[{"id":"q/ok","path":"q/ok.png"}]}
            """.trimIndent(),
        )

        assertTrue(source.verify(manifest).isEmpty())
    }

    @Test
    fun `verify rejects path escaping base dir`(@TempDir dir: Path) {
        val source = FileImageManifestSource(dir)
        val manifest = loadInline(
            source,
            dir,
            """
            {"images":[{"id":"evil","path":"../../secret.png"}]}
            """.trimIndent(),
        )

        val problems = source.verify(manifest)

        assertEquals(1, problems.size)
        assertTrue(problems.first().contains("escapes base dir"))
    }

    @Test
    fun `verify rejects oversized file`(@TempDir dir: Path) {
        dir.resolve("q").createDirectories()
        Files.write(dir.resolve("q/big.png"), ByteArray(2048))
        val source = FileImageManifestSource(dir)
        val manifest = loadInline(
            source,
            dir,
            """
            {"images":[{"id":"q/big","path":"q/big.png","maxBytes":1024}]}
            """.trimIndent(),
        )

        val problems = source.verify(manifest)

        assertEquals(1, problems.size)
        assertTrue(problems.first().contains("too large"))
    }

    @Test
    fun `verify reports duplicate ids`(@TempDir dir: Path) {
        Files.write(dir.resolve("manifest.json"), ByteArray(0))
        val source = FileImageManifestSource(dir)
        val manifest = loadInline(
            source,
            dir,
            """
            {"images":[
              {"id":"dup","path":"a.png"},
              {"id":"dup","path":"b.png"}
            ]}
            """.trimIndent(),
        )

        val problems = source.verify(manifest)

        assertTrue(problems.any { it.contains("duplicate image id") })
    }

    /**
     * Реальный контент: манифест должен загружаться и все объявленные файлы
     * обязаны существовать. Это ловит случай «переименовал файл, забыл манифест».
     */
    @Test
    fun `real content manifest is valid`() {
        val base = projectRoot().resolve("content/images")
        org.junit.jupiter.api.Assumptions.assumeTrue(
            base.toFile().isDirectory,
            "private content/images is not present",
        )
        val source = FileImageManifestSource(base)

        val result = source.load()
        assertTrue(
            result is org.oncraft.core.errors.Result.Success,
            "manifest must load: $result",
        )
        val manifest = (result as org.oncraft.core.errors.Result.Success).value

        assertFalse(manifest.images.isEmpty(), "manifest must not be empty")

        val problems = source.verify(manifest)
        assertTrue(problems.isEmpty(), "manifest problems: $problems")
    }

    private fun loadInline(
        source: FileImageManifestSource,
        dir: Path,
        json: String,
    ) = run {
        dir.resolve("manifest.json").writeText(json)
        val result = source.load()
        (result as org.oncraft.core.errors.Result.Success).value
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }
}
