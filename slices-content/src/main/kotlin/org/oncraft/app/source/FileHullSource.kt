package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.streams.toList

/**
 * TD-22-hull-slots: загружает HullBlueprint из content/hulls (JSON).
 *
 * Один JSON = один hull. Битый файл -> warning в stderr, не краш.
 * Пустая папка -> Result.Success(emptyList()).
 */
class FileHullSource(
    private val baseDir: Path
) {
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<HullBlueprint>> {
        if (!Files.exists(baseDir)) return Result.Success(emptyList())
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Hulls path is not a directory: $baseDir")
            )
        }
        return try {
            val files = Files.list(baseDir)
                .filter { it.isRegularFile() && it.extension == "json" }
                .toList()
            val result = mutableListOf<HullBlueprint>()
            files.forEach { file ->
                try {
                    val json = Files.readString(file, Charsets.UTF_8)
                    result += mapper.readValue(json, HullBlueprint::class.java)
                } catch (e: Exception) {
                    System.err.println(
                        "Warning: failed to load hull from $file: ${e.message}"
                    )
                }
            }
            Result.Success(result)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Hulls load failed: ${e.message}", e)
            )
        }
    }
}
