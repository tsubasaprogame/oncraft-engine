package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.market.model.Market
import java.nio.file.Files
import java.nio.file.Path

/**
 * TD-22 F2: reads all *.json from content/markets/.
 *
 * Each file is a standalone Market object (no wrapper).
 * Fail-safe: bad file is skipped with warning to stderr.
 */
class FileMarketSource(private val baseDir: Path) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<Market>> {
        if (!Files.exists(baseDir) || !Files.isDirectory(baseDir)) {
            return Result.Success(emptyList())
        }
        val files = Files.list(baseDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }.toList()
        }
        val result = mutableListOf<Market>()
        for (path in files) {
            try {
                val json = Files.readString(path, Charsets.UTF_8)
                result += mapper.readValue(json, Market::class.java)
            } catch (e: Exception) {
                System.err.println("[FileMarketSource] skip ${path.fileName}: ${e.message}")
            }
        }
        return Result.Success(result)
    }
}
