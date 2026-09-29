package org.oncraft.app.source

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.streams.toList

/**
 * Загружает default-ассеты из content/blueprints/defaults (JSON-файлы).
 *
 * Формат файла: { "type": "ship", "asset": "ships/default" }
 * Один JSON = один тип. Битый файл -> warning в stderr, не краш.
 * Пустая папка -> Result.Success(emptyList()).
 */
class FileAssetDefaultsSource(
    private val baseDir: Path
) {

    data class AssetDefault @JsonCreator constructor(
        @JsonProperty("type") val type: String,
        @JsonProperty("asset") val asset: String
    )

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<AssetDefault>> {
        if (!Files.exists(baseDir)) return Result.Success(emptyList())
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Asset defaults path is not a directory: $baseDir")
            )
        }
        return try {
            val files = Files.list(baseDir)
                .filter { it.isRegularFile() && it.extension == "json" }
                .toList()
            val result = mutableListOf<AssetDefault>()
            files.forEach { file ->
                try {
                    val json = Files.readString(file, Charsets.UTF_8)
                    val dto = mapper.readValue(json, AssetDefault::class.java)
                    if (dto.type.isBlank() || dto.asset.isBlank()) {
                        System.err.println(
                            "Warning: asset default in $file has blank fields, skipped"
                        )
                        return@forEach
                    }
                    result += dto
                } catch (e: Exception) {
                    System.err.println(
                        "Warning: failed to load asset default from $file: ${e.message}"
                    )
                }
            }
            Result.Success(result)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Asset defaults load failed: ${e.message}", e)
            )
        }
    }
}
