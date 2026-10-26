package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.activity.model.ImageManifest
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path

/**
 * ACTIVITY Фаза 4a: загрузка каталога картинок (`content/images/manifest.json`).
 *
 * ## Поведение при ошибках — по образцу [FileActivitySource]
 *
 * Отсутствующий манифест — **не ошибка**: картинки опциональны, квест должен
 * работать и без них. Но **битый** манифест даёт `Result.Failure`, а не
 * пустой каталог — иначе вызывающий не сможет отличить «картинок нет»
 * от «картинки сломаны».
 *
 * ## Где принимается решение о fail-safe
 *
 * Источник **возвращает ошибку**, а не глушит её сам. Выбор «упасть или
 * продолжить» делает [RegistrySlices.load] — сейчас это fail-safe:
 * предупреждение в stderr, пустой `ImageManifest`, игра стартует.
 *
 * **Решение 2026—10-26, осознанное:** битый манифест **не блокирует бут**.
 * Причина: квест без картинок играбелен (image view деградирует до текста),
 * а падение на старте из-за картинки хуже, чем тихая деградация.
 *
 * **Цена решения:** игрок не узнает о проблеме — только тот, кто смотрит
 * в stderr. Для релиза нужен видимый индикатор (значок в настройках или
 * отладочный экран). Записано в [docs/TD-22-f3-economy-design.md] как
 * «content health» — задача на потом, не блокер.
 *
 * ## Проверка файлов
 *
 * Сам файл здесь **не читается** — только объявляется. Загрузка пикселей живёт
 * в UI-слое (`ImageBitmap`), потому что `:slices-content` не должен зависеть
 * от Compose. Проверка существования и размера — отдельным методом [verify],
 * чтобы её мог вызвать валидатор контента без загрузки в память.
 */
class FileImageManifestSource(
    private val baseDir: Path,
) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val manifestFile: Path get() = baseDir.resolve("manifest.json")

    fun load(): Result<ImageManifest> {
        if (!Files.exists(manifestFile)) {
            return Result.Success(ImageManifest())
        }
        return try {
            val json = Files.readString(manifestFile, Charsets.UTF_8)
            val manifest = mapper.readValue(json, ImageManifest::class.java)
            Result.Success(manifest)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError(
                    "Image manifest load failed: ${e.message}",
                    e,
                ),
            )
        }
    }

    /**
     * Проверить, что объявленные файлы существуют и не превышают лимит.
     *
     * Возвращает список проблем **текстом**, а не исключений: вызывающий решает,
     * валить загрузку или только предупредить. Размер проверяется по метаданным
     * файла — в память ничего не читается.
     *
     * @return пустой список, если всё в порядке
     */
    fun verify(manifest: ImageManifest): List<String> {
        val problems = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (entry in manifest.images) {
            if (entry.id.isBlank()) {
                problems += "image with blank id"
                continue
            }
            if (!seen.add(entry.id)) {
                problems += "duplicate image id: ${entry.id}"
            }
            if (entry.path.isBlank()) {
                problems += "image '${entry.id}' has blank path"
                continue
            }
            if (entry.path.contains("..")) {
                problems += "image '${entry.id}' path escapes base dir: ${entry.path}"
                continue
            }
            val file = baseDir.resolve(entry.path).normalize()
            if (!Files.exists(file)) {
                problems += "image '${entry.id}' missing file: ${entry.path}"
                continue
            }
            val size = runCatching { Files.size(file) }.getOrDefault(0L)
            if (size > entry.maxBytes) {
                problems += "image '${entry.id}' too large: $size > ${entry.maxBytes}"
            }
        }
        return problems
    }
}
