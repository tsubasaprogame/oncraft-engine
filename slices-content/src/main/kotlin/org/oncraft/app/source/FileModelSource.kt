package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.streams.toList

/**
 * Каркас модели в JSON — формат редактора (`ModelEditor`).
 *
 * ## Почему тип живёт здесь, а не в отдельном модуле
 *
 * Модель нужна **только** загрузчику и редактору. Отдельный Gradle-модуль
 * ради двух data-классов добавил бы модуль в граф сборки и ничего не дал:
 * `:core` уже знает про ассеты, но каркас — не ассет, а геометрия.
 *
 * Тип держим рядом с источником: когда появится игровой рендер, его
 * зависимости (`WireModel` из `:ui-desktop`) всё равно нельзя тянуть
 * в `:slices-content` — UI-слой не должен протекать в контент.
 *
 * @param id идентификатор модели; в файле, а не только в имени — после
 *   `Save as...` имя файла может отличаться
 */
data class WireModelJson(
    val id: String = "",
    val vertices: List<VertexJson> = emptyList(),
    val edges: List<EdgeJson> = emptyList(),
)

/** Вершина каркаса в условных единицах модели. */
data class VertexJson(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)

/** Ребро: индексы двух вершин в списке [WireModelJson.vertices]. */
data class EdgeJson(val start: Int = 0, val end: Int = 0)

/**
 * Загрузка каркасов из каталога моделей контента (`content/models`).
 *
 * Поведение при ошибках — как у [FileActivitySource]: битый файл
 * **пропускается с предупреждением**, остальные грузятся. Один испорченный
 * каркас не должен лишать игрока всех моделей.
 */
class FileModelSource(
    private val baseDir: Path,
) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<WireModelJson>> {
        if (!Files.exists(baseDir)) return Result.Success(emptyList())
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Models path is not a directory: $baseDir")
            )
        }
        return try {
            val files = Files.list(baseDir)
                .filter { it.isRegularFile() && it.extension == "json" }
                .toList()
            val result = mutableListOf<WireModelJson>()
            files.forEach { file ->
                try {
                    val json = Files.readString(file, Charsets.UTF_8)
                    result += mapper.readValue(json, WireModelJson::class.java)
                } catch (e: Exception) {
                    System.err.println(
                        "Warning: failed to load model from $file: ${e.message}"
                    )
                }
            }
            Result.Success(result)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Models load failed: ${e.message}", e)
            )
        }
    }
}
