package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.activity.model.Activity
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.streams.toList

class FileActivitySource(
    private val baseDir: Path
) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<Activity>> {
        if (!Files.exists(baseDir)) return Result.Success(emptyList())
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Activities path is not a directory: $baseDir")
            )
        }
        return try {
            val files = Files.list(baseDir)
                .filter { it.isRegularFile() && it.extension == "json" }
                .toList()
            val result = mutableListOf<Activity>()
            files.forEach { file ->
                try {
                    val json = Files.readString(file, Charsets.UTF_8)
                    result += mapper.readValue(json, Activity::class.java)
                } catch (e: Exception) {
                    System.err.println(
                        "Warning: failed to load activity from $file: ${e.message}"
                    )
                }
            }
            Result.Success(result)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Activities load failed: ${e.message}", e)
            )
        }
    }
}
