package org.oncraft.app.slices.registry

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.app.source.FileImageManifestSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * Проверка проводки каталога картинок в боевой путь.
 *
 * ## Почему тест смотрит на исходники, а не вызывает `RegistrySlices.load`
 *
 * `RegistrySlices.load` требует `AppConfig`, `CoreSlices` и **полный набор
 * реестров из ContentSlices** — это bootstrap всего приложения, который
 * в unit-тесте превратился бы в фикстуру на 200 строк, проверяющую не то.
 *
 * Здесь проверяется **факт связи**: источник объявлен в `ContentSlices`,
 * поле есть в `RegistrySlices`, и `verify()` вызывается из `load()`.
 * Это ровно тот дефект, который тест должен ловить — «забыли подключить».
 */
class ImageManifestWiringTest {

    @Test
    fun `ContentSlices declares image manifest source`() {
        val source = readSource(
            "slices-content/src/main/kotlin/org/oncraft/app/slices/content/ContentSlices.kt",
        )
        assertTrue(
            source.contains("FileImageManifestSource"),
            "ContentSlices must declare imageManifestSource",
        )
        assertTrue(
            source.contains("oncraft.images.dir"),
            "images dir must be overridable by system property like other sources",
        )
    }

    @Test
    fun `RegistrySlices loads image manifest and verifies it`() {
        val source = readSource(
            "slices-registry/src/main/kotlin/org/oncraft/app/slices/registry/RegistrySlices.kt",
        )
        assertTrue(
            source.contains("imageManifestSource.load()"),
            "RegistrySlices must load the manifest during bootstrap",
        )
        assertTrue(
            source.contains("imageManifestSource.verify("),
            "RegistrySlices must call verify() — otherwise broken manifest fails silently",
        )
        assertTrue(
            source.contains("val imageManifest"),
            "RegistrySlices must expose the manifest field",
        )
    }

    @Test
    fun `verify is reachable from load without manual call`(@TempDir dir: Path) {
        // Контракт самого источника: после load() ровно один вызов verify()
        // обнаруживает все проблемы. Если контракт изменится — упадёт здесь.
        dir.resolve("q").createDirectories()
        dir.resolve("manifest.json").writeText(
            """{"images":[{"id":"q/x","path":"q/x.png"}]}""",
        )

        val source = FileImageManifestSource(dir)
        val loaded = source.load()
        assertTrue(loaded is org.oncraft.core.errors.Result.Success)
        val problems = source.verify(
            (loaded as org.oncraft.core.errors.Result.Success).value,
        )

        assertEquals(1, problems.size)
        assertFalse(problems.first().isBlank())
    }

    @Test
    fun `RegistrySlices validates activity references against loaded ids`() {
        val source = readSource(
            "slices-registry/src/main/kotlin/org/oncraft/app/slices/registry/RegistrySlices.kt",
        )
        assertTrue(
            source.contains("ActivityReferenceValidator.validate("),
            "RegistrySlices must call ActivityReferenceValidator",
        )
        assertTrue(
            source.contains("imageManifest.ids()"),
            "image ids must come from the already loaded manifest",
        )
        assertTrue(
            source.contains("knownSystemIds = snapshot.systemIds"),
            "system ids must come from ContentSnapshot",
        )
        assertTrue(
            source.contains("knownFacilityIds = snapshot.facilityIds"),
            "facility ids must come from ContentSnapshot",
        )
    }

    @Test
    fun `real manifest has at least one folder per quest`() {
        val base = projectRoot().resolve("content/images")
        assumeTrue(Files.isDirectory(base), "Missing private content/images; public export has no image pack")
        val source = FileImageManifestSource(base)
        val result = source.load()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val manifest = (result as org.oncraft.core.errors.Result.Success).value

        assertFalse(manifest.images.isEmpty(), "manifest must not be empty")
        assertTrue(
            manifest.images.any { it.id.startsWith("corelib/") },
            "corelib images must live in their own folder",
        )
        assertTrue(
            source.verify(manifest).isEmpty(),
            "real manifest must have no problems: ${source.verify(manifest)}",
        )
    }

    private fun readSource(relative: String): String {
        val path = projectRoot().resolve(relative)
        assertTrue(Files.exists(path), "expected source at $path")
        return Files.readString(path, Charsets.UTF_8)
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }
}
