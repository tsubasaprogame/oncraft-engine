package org.oncraft.app.settings

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.oncraft.core.settings.AppSettings
import java.io.File

/**
 * c.8.1: загрузка / сохранение settings.json.
 * Файл лежит в saves/, отдельно от player.json.
 */
class SettingsStore(private val saveDir: File) {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val file: File get() = File(saveDir, "settings.json")

    fun load(): AppSettings {
        if (!file.exists()) return AppSettings()
        return try {
            mapper.readValue<AppSettings>(file.readText())
        } catch (e: Exception) {
            System.err.println("[Settings] load failed: ${e.message}")
            AppSettings()
        }
    }

    fun save(settings: AppSettings) {
        try {
            saveDir.mkdirs()
            file.writeText(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(settings))
        } catch (e: Exception) {
            System.err.println("[Settings] save failed: ${e.message}")
        }
    }
}
