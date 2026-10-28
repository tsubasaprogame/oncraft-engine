package org.oncraft.ui.desktop.minigame

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.io.File
import org.oncraft.minigame.bomber.BomberConfig

/**
 * ACTIVITY Фаза 5: чтение конфигов мини-игр из `content/minigames/`.
 *
 * ## Почему загрузка здесь, а не в `:slices-content`
 *
 * Контроллеры контента (`FileXxxSource`) грузят то, что нужно **домену**.
 * Мини-игры — врата в UI (`LayerRulesTest`: движок квестов об играх не знает).
 * Грузить их в контент-слой значило бы протащить `:minigame-model` туда,
 * где он не нужен.
 *
 * ## Почему кэш в памяти
 *
 * Файл не меняется во время партии, а читается на каждой рекомпозиции зоны
 * действий. Парсинг JSON на каждый кадр — лишняя работа без пользы.
 */
object MinigameConfigLoader {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val cache = mutableMapOf<String, BomberConfig?>()

    /**
     * Конфиг «Бомбера» по `configId` из `MinigameRef`.
     *
     * `null` при отсутствии файла или битом JSON — экран покажет
     * диагностику вместо падения квеста.
     */
    fun bomber(
        configId: String?,
        baseDir: File = File("content/minigames"),
    ): BomberConfig? {
        val id = configId?.takeIf { it.isNotBlank() } ?: "bomber"
        val key = "$baseDir/$id"
        return cache.getOrPut(key) { load(File(baseDir, "$id.json")) }
    }

    /** Только для тестов: сбросить кэш между случаями. */
    fun clearCache() = cache.clear()

    private fun load(file: File): BomberConfig? = try {
        if (!file.exists()) null
        else mapper.readValue(file.readText(Charsets.UTF_8), BomberConfig::class.java)
    } catch (e: Exception) {
        null
    }
}
