package org.oncraft.ui.desktop.render

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import java.io.File

/**
 * Загрузчик спрайтов. Читает PNG/JPG из content/assets/, кэширует ImageBitmap.
 *
 * Корень берётся из системного свойства oncraft.assets.dir.
 * Fallback: content/assets (относительно CWD).
 *
 * Не асинхронный — файлы локальные, быстрые. Первый load читает с диска,
 * последующие — из кэша.
 */
object AssetLoader {

    private val cache = mutableMapOf<String, ImageBitmap?>()
    private val rootPath: String by lazy {
        System.getProperty("oncraft.assets.dir") ?: "content/assets"
    }

    /**
     * Загрузить спрайт по относительному пути от корня assets.
     * Пример: load("backgrounds/galaxy.jpg") -> ImageBitmap
     *
     * Возвращает null, если файл не найден или ошибка чтения.
     * Null кэшируется — повторный вызов не читает диск.
     */
    fun load(relativePath: String): ImageBitmap? {
        if (cache.containsKey(relativePath)) return cache[relativePath]
        val result = try {
            val file = File(rootPath, relativePath)
            if (!file.exists()) {
                System.err.println("[AssetLoader] not found: ${file.absolutePath}")
                null
            } else {
                val bytes = file.readBytes()
                Image.makeFromEncoded(bytes).toComposeImageBitmap()
            }
        } catch (e: Exception) {
            System.err.println("[AssetLoader] failed to load '$relativePath': ${e.message}")
            null
        }
        cache[relativePath] = result
        return result
    }

    /** Очистить кэш (для теста). */
    fun clearCache() = cache.clear()

    /** Спрайт корабля игрока. */
    fun loadPlayerShip(): ImageBitmap? = load("ships/player.png")

    /** Спрайт солнца для системы. Пока один на все. */
    fun loadStar(): ImageBitmap? = load("stars/sol.png")

    /**
     * Спрайт планеты по типу. Цепочка fallback:
     * свой PNG -> Kenney planet -> null (вызывающий нарисует кружок).
     */
    fun loadPlanetSprite(type: org.oncraft.space.model.PlanetType): ImageBitmap? {
        val path = when (type) {
            org.oncraft.space.model.PlanetType.HABITABLE -> "planets/habitable.png"
            org.oncraft.space.model.PlanetType.DESERT    -> "planets/desert.png"
            org.oncraft.space.model.PlanetType.LAVA      -> "planets/lava.png"
            org.oncraft.space.model.PlanetType.ICE       -> "kenney_planets/Planets/planet03.png"
            org.oncraft.space.model.PlanetType.OCEAN     -> "kenney_planets/Planets/planet05.png"
            org.oncraft.space.model.PlanetType.ROCKY     -> "kenney_planets/Planets/planet09.png"
            org.oncraft.space.model.PlanetType.GAS_GIANT -> "kenney_planets/Planets/planet01.png"
            org.oncraft.space.model.PlanetType.GREENHOUSE -> "kenney_planets/Planets/planet04.png"
            org.oncraft.space.model.PlanetType.MOON      -> "kenney_planets/Planets/planet08.png"
        }
        return load(path)
    }
}
