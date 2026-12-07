package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.faction.model.Faction
import org.oncraft.faction.model.FactionSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile

/**
 * Загружает все *.json из указанной директории как Faction.
 * Скипает файлы, которые не парсятся, с warning.
 */
class FileFactionSource(
    private val baseDir: Path
) : FactionSource {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    override suspend fun load(): Result<List<Faction>> {
        // TODO(TD-XX): unify suspend — FileFactionSource единственный suspend
        // источник. Унифицировать сигнатуру с остальными либо оставить
        // как единственное исключение с явной причиной.
        if (!Files.exists(baseDir)) {
            return Result.Success(emptyList())
        }
        return try {
            val files = Files.list(baseDir)
                .filter { it.isRegularFile() && it.extension == "json" }
                .toList()
            val factions = mutableListOf<Faction>()
            files.forEach { file ->
                try {
                    val json = Files.readString(file)
                    val faction = mapper.readValue(json, Faction::class.java)
                    factions += faction
                } catch (e: Exception) {
                    System.err.println("Warning: failed to load faction from $file: ${e.message}")
                }
            }
            Result.Success(factions)
        } catch (e: Exception) {
            Result.Failure(OnCraftError.SourceError("Failed to load factions: ${e.message}", e))
        }
    }
}
