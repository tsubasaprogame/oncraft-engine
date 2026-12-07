package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.stat.model.StatConfig
import java.nio.file.Files
import java.nio.file.Path

/**
 * TD-?? F: reads all *.json from content/stats/.
 *
 * Each file is a standalone StatConfig object (no wrapper).
 * Fail-safe: bad file is skipped with warning to stderr.
 *
 * Returns Map<fileNameWithoutExtension, StatConfig> —
 * key is the file stem (e.g. "corelib" from "corelib.json").
 */
class FileStatConfigSource(private val baseDir: Path) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<Map<String, StatConfig>> {
        if (!Files.exists(baseDir) || !Files.isDirectory(baseDir)) {
            return Result.Success(emptyMap())
        }
        val files = Files.list(baseDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }.toList()
        }
        val result = mutableMapOf<String, StatConfig>()
        for (path in files) {
            try {
                val json = Files.readString(path, Charsets.UTF_8)
                val config = mapper.readValue(json, StatConfig::class.java)
                val key = path.fileName.toString().removeSuffix(".json")
                result[key] = config
            } catch (e: Exception) {
                System.err.println("[FileStatConfigSource] skip ${path.fileName}: ${e.message}")
            }
        }
        return Result.Success(result)
    }
}
