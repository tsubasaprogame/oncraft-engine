package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.social.model.SocialConfig
import java.nio.file.Files
import java.nio.file.Path

/**
 * TD-116: reads all *.json from content/social/.
 *
 * Each file is a standalone SocialConfig object (no wrapper).
 * Fail-safe: bad file is skipped with warning to stderr.
 *
 * Returns Map<fileNameWithoutExtension, SocialConfig> —
 * key is the file stem (e.g. "corelib" from "corelib.json").
 */
class FileSocialConfigSource(private val baseDir: Path) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<Map<String, SocialConfig>> {
        if (!Files.exists(baseDir) || !Files.isDirectory(baseDir)) {
            return Result.Success(emptyMap())
        }
        val files = Files.list(baseDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }.toList()
        }
        val result = mutableMapOf<String, SocialConfig>()
        for (path in files) {
            try {
                val json = Files.readString(path, Charsets.UTF_8)
                val config = mapper.readValue(json, SocialConfig::class.java)
                val key = path.fileName.toString().removeSuffix(".json")
                result[key] = config
            } catch (e: Exception) {
                System.err.println("[FileSocialConfigSource] skip ${path.fileName}: ${e.message}")
            }
        }
        return Result.Success(result)
    }
}
