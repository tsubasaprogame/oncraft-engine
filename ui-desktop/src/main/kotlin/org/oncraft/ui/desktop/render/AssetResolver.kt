package org.oncraft.ui.desktop.render

import androidx.compose.ui.graphics.ImageBitmap
import org.oncraft.blueprint.engine.AssetRegistry
import org.oncraft.core.asset.AssetRef

/**
 * TD-74 Шов 1: единственная точка получения спрайтов.
 *
 * Заменяет прямые вызовы `assetRegistry.resolvePath(...) + AssetLoader.load(...)`,
 * которые были разбросаны по UI-файлам.
 *
 * Цепочка резолва (реализована в `AssetRegistry.resolvePath`):
 *   ref.custom -> ref.standard -> defaults по типу -> null
 *
 * null означает «рисуй примитив» (кружок) — вызывающий решает сам.
 *
 * Анимация: если путь указывает на спрайт-лист или набор кадров
 * (`ships/player.png` + `ships/player_2.png`), используй [resolveFrames].
 */
internal object AssetResolver {

    /**
     * Кэш резолва: (ref + types) -> path.
     * Нужен, потому что resolvePath делает перебор, а вызывается каждый кадр.
     */
    private val pathCache = mutableMapOf<String, String?>()

    /** Собрать ключ кэша из ref и цепочки типов. */
    private fun cacheKey(ref: AssetRef?, types: Array<out String>): String =
        "${ref?.custom}|${ref?.standard}|${types.joinToString(",")}"

    /**
     * Разрешить путь ассета без загрузки битмапа.
     * Полезно, когда нужен сам путь (логи, отладка, кэш по пути).
     */
    fun resolvePath(
        registry: AssetRegistry,
        ref: AssetRef?,
        vararg types: String,
    ): String? {
        val key = cacheKey(ref, types)
        if (pathCache.containsKey(key)) return pathCache[key]
        val path = registry.resolvePath(ref, *types)
        pathCache[key] = path
        return path
    }

    /**
     * Загрузить спрайт. Единственный способ получить картинку в UI.
     *
     * @param registry реестр ассетов из RootSlices
     * @param ref ссылка из модели (Planet.image и т.п.), может быть null
     * @param types цепочка fallback по типу, от точного к общему:
     *              ("planet:HABITABLE", "planet", "celestial")
     */
    fun resolve(
        registry: AssetRegistry,
        ref: AssetRef?,
        vararg types: String,
    ): ImageBitmap? {
        val path = resolvePath(registry, ref, *types) ?: return null
        return AssetLoader.load(path)
    }

    /**
     * Загрузить кадры анимации.
     *
     * Соглашение об именах: базовый путь + суффикс кадра.
     *   frames(registry, ref, "ships/player", 4)
     *     -> ships/player_0.png, ships/player_1.png, ...
     *
     * Если кадры не найдены — вернёт пустой список, вызывающий рисует примитив.
     * Если найден только `_0` — вернёт список из одного кадра (статичный спрайт).
     *
     * @param basePath путь без расширения и без номера кадра
     * @param count ожидаемое число кадров
     */
    fun resolveFrames(
        registry: AssetRegistry,
        basePath: String,
        count: Int,
    ): List<ImageBitmap> {
        val frames = mutableListOf<ImageBitmap>()
        for (i in 0 until count) {
            val bmp = AssetLoader.load("${basePath}_$i.png") ?: break
            frames += bmp
        }
        return frames
    }

    /**
     * Загрузить спрайт по конвенционному пути (без AssetRef и реестра).
     *
     * Для объектов БЕЗ поля image в модели (Facility, поверхность планеты):
     * путь строится из id, а не из defaults[type].
     *
     * @param pathTemplate шаблон с подстановкой id, например "facilities/%s.png"
     */
    fun resolveByConvention(id: String, pathTemplate: String): ImageBitmap? {
        val path = pathTemplate.format(id)
        return AssetLoader.load(path)
    }

    /**
     * Сбросить кэш путей (для теста или при смене content).
     */
    fun clearCache() {
        pathCache.clear()
    }
}
