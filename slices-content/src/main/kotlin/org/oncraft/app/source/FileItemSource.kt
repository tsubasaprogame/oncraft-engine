package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.template.model.Template
import java.nio.file.Files
import java.nio.file.Path

/**
 * TD-22: Читает все *.json из директории content/items/.
 *
 * Каждый файл — отдельный ItemTemplate с полем "kind": "item"
 * (Jackson sealed polymorphism из Template.kt).
 *
 * Отличие от FileTemplateSource: тот читает один файл с обёрткой
 * { "templates": [...] }, этот — папку с отдельными объектами.
 *
 * Fail-safe: битый файл — warning в stderr, не краш.
 */
class FileItemSource(private val baseDir: Path) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun load(): Result<List<Template>> {
        if (!Files.exists(baseDir) || !Files.isDirectory(baseDir)) {
            return Result.Success(emptyList())
        }
        val files = Files.list(baseDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }
                .toList()
        }
        val result = mutableListOf<Template>()
        for (path in files) {
            try {
                val json = Files.readString(path, Charsets.UTF_8)
                result += mapper.readValue(json, Template::class.java)
            } catch (e: Exception) {
                System.err.println("[FileItemSource] skip ${path.fileName}: ${e.message}")
            }
        }
        return Result.Success(result)
    }
}
