package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxySource
import org.oncraft.galaxy.model.validation.GalaxyValidator
import org.oncraft.space.model.StarSystem
import java.nio.file.Files
import java.nio.file.Path

class FileGalaxySource(
    private val baseDir: Path,
    private val systemsDir: Path,
    private val fileName: String = "milky_way.json"
) : GalaxySource {

    override val id: String = "file-galaxy"

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    /**
     * TD-4.7d: load full StarSystem from systemsDir/<id>.json.
     * Falls back to stub on failure.
     */
    private fun loadSystemOrStub(systemId: String, stub: StarSystem): StarSystem {
        val path = systemsDir.resolve("$systemId.json")
        if (!Files.exists(path)) return stub
        return try {
            val sysJson = Files.readString(path, Charsets.UTF_8)
            mapper.readValue(sysJson, StarSystem::class.java)
        } catch (e: Exception) {
            System.err.println(
                "[FileGalaxySource] Failed to load system '$systemId': ${e.message}"
            )
            stub
        }
    }

    override suspend fun load(): Result<Galaxy> {
        val path = baseDir.resolve(fileName)
        if (!Files.exists(path)) {
            return Result.Failure(
                OnCraftError.SourceError("Galaxy file not found: $path")
            )
        }
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val galaxy = mapper.readValue(json, Galaxy::class.java)
            
            // TD-4.7d: eager-load each StarSystem from systemsDir.
            val merged = galaxy.copy(
                systems = galaxy.systems.mapValues { (id, stub) -> loadSystemOrStub(id, stub) }
            )
            
            // Validate galaxy structure
            val report = GalaxyValidator().validate(merged)
            if (!report.isValid) {
                val errorMessages = report.errors.joinToString("; ")
                return Result.Failure(
                    OnCraftError.ValidationError("Galaxy validation failed: $errorMessages")
                )
            }
            
            // Log warnings to stderr
            if (report.warnings.isNotEmpty()) {
                report.warnings.forEach { warning ->
                    System.err.println("[Galaxy Warning] $warning")
                }
            }
            
            Result.Success(merged)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError("Failed to parse galaxy: ${e.message}", e)
            )
        }
    }
}
