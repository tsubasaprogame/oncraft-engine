package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.space.model.StarSystem
import java.nio.file.Files
import java.nio.file.Path

class FileSystemMapSource(
    private val baseDir: Path,
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
) {

    fun load(systemId: String): Result<StarSystem> {
        val path = baseDir.resolve("$systemId.json")
        if (!Files.exists(path)) {
            return Result.Failure(
                OnCraftError.SourceError("System map not found: $path")
            )
        }
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val map = mapper.readValue(json, StarSystem::class.java)
            Result.Success(map)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError("Failed to parse $systemId: ${e.message}", e)
            )
        }
    }
}
