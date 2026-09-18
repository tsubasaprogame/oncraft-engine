package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.mission.model.Mission
import java.nio.file.Files
import java.nio.file.Path
import kotlin.streams.toList

/**
 * Загружает миссии из директории.
 *
 * Формат: каждый .json файл — одна Mission.
 * Директория рекурсивно не обходится — только файлы верхнего уровня.
 */
class FileMissionSource(
    private val baseDir: Path,
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
) {
    fun load(): Result<List<Mission>> {
        if (!Files.exists(baseDir)) {
            return Result.Success(emptyList())
        }
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Missions path is not a directory: $baseDir")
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
            val successMissions = mutableListOf<Mission>()
            for (r in results) {
                when (r) {
                    is Result.Success<*> -> successMissions.add(r.value as Mission)
                    is Result.Failure -> failureMessages.add(r.error.message ?: "unknown")
                }
            }
            if (failureMessages.isNotEmpty()) {
                return Result.Failure(
                    OnCraftError.ParseError(
                        "Failed to load ${failureMessages.size} mission(s): " +
                        failureMessages.joinToString("; ")
                    )
                )
            }
            Result.Success(successMissions)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Mission load failed: ${e.message}", e)
            )
        }
    }

    private fun loadOne(path: Path): Result<Mission> {
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val mission = mapper.readValue(json, Mission::class.java)
            Result.Success(mission)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError(
                    "Failed to parse ${path.fileName}: ${e.message}", e
                )
            )
        }
    }
}
