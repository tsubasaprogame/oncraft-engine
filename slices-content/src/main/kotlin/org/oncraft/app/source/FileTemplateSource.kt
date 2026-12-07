package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.template.model.Template
import java.nio.file.Files
import java.nio.file.Path

class FileTemplateSource(
    private val baseDir: Path,
    private val fileName: String = "starter.json"
) {
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private data class TemplateFile(val templates: List<Template> = emptyList())

    fun load(): Result<List<Template>> {
        val path = baseDir.resolve(fileName)
        if (!Files.exists(path)) {
            return Result.Failure(
                OnCraftError.SourceError("Templates file not found: $path")
            )
        }
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val file = mapper.readValue(json, TemplateFile::class.java)
            Result.Success(file.templates)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError("Failed to parse templates: ${e.message}", e)
            )
        }
    }
}
