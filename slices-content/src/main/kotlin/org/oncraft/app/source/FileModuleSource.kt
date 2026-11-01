package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.streams.toList

/**
 * Загружает ModuleBlueprint из content/modules (JSON-файлы).
 *
 * Один JSON = один модуль. Битый файл -> warning в stderr, не краш.
 * Пустая папка или отсутствующая папка -> Result.Success(emptyList()).
 */
class FileModuleSource(
    private val baseDir: Path
) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<ModuleBlueprint>> {
        if (!Files.exists(baseDir)) return Result.Success(emptyList())
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Modules path is not a directory: $baseDir")
            )
        }
        return try {
            val files = Files.list(baseDir)
                .filter { it.isRegularFile() && it.extension == "json" }
                .toList()
            val result = mutableListOf<ModuleBlueprint>()
            files.forEach { file ->
                try {
                    val json = Files.readString(file, Charsets.UTF_8)
                    result += mapper.readValue(json, ModuleBlueprint::class.java)
                } catch (e: Exception) {
                    System.err.println(
                        "Warning: failed to load module from $file: ${e.message}"
                    )
                }
            }
            Result.Success(result)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Modules load failed: ${e.message}", e)
            )
        }
    }
}
