package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.streams.toList

/**
 * Загружает blueprint-ы из директории.
 *
 * Формат: каждый .json файл — один EntityBlueprint (не массив).
 * Директория рекурсивно не обходится — только файлы верхнего уровня.
 */
class FileBlueprintSource(
    private val baseDir: Path
) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<EntityBlueprint>> {
        if (!Files.exists(baseDir)) {
            return Result.Success(emptyList())
        }
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Blueprint path is not a directory: $baseDir")
            )
        }
        return try {
            val results = Files.list(baseDir).use { stream ->
                stream
                    .filter { it.fileName.toString().endsWith(".json") }
                    .map { path -> loadOne(path) }
                    .toList()
            }
            val failureMessages = mutableListOf<String>()
            val successBlueprints = mutableListOf<EntityBlueprint>()
            for (r in results) {
                when (r) {
                    is Result.Success<*> -> successBlueprints.add(r.value as EntityBlueprint)
                    is Result.Failure -> failureMessages.add(r.error.message ?: "unknown")
                }
            }
            if (failureMessages.isNotEmpty()) {
                return Result.Failure(
                    OnCraftError.ParseError(
                        "Failed to load ${failureMessages.size} blueprint(s): " +
                        failureMessages.joinToString("; ")
                    )
                )
            }
            Result.Success(successBlueprints)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Blueprint load failed: ${e.message}", e)
            )
        }
    }

    private fun loadOne(path: Path): Result<EntityBlueprint> {
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val blueprint = mapper.readValue(json, EntityBlueprint::class.java)
            Result.Success(blueprint)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError(
                    "Failed to parse ${path.fileName}: ${e.message}", e
                )
            )
        }
    }
}
