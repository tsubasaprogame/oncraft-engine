package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-22-quest-corelib Phase 1: resolve сцены дня по флагам игрока.
 *
 * Отличия от AuthorLineResolver:
 *   - Нет mode (author_mode) — сцена от него не зависит.
 *   - Приоритет ключей задаётся ПОРЯДКОМ в JSON (LinkedHashMap),
 *     а не в коде. Первый совпавший ключ побеждает.
 *   - Fallback: d{day}.default → d{day} → null (тогда UI берёт Step.sceneText).
 *
 * Фильтр по дню: флаги будущих дней НЕ участвуют, флаги текущего дня — участвуют.
 * Формат флага: "corelib.day2.honest" → day=2, suffix="honest".
 * Для d3.scene берём флаги с day <= 3 (нужно для ночных сцен d4_night, d2_night,
 * которые обязаны реагировать на выбор того же дня: alloc_avoided, author_trusts).
 *
 * Формат ключей в activity.daySceneVariants:
 *   "d3.author_trusts"     — флаг author_trusts установлен
 *   "d3.alloc_active"      — флаг alloc_active установлен
 *   "d3.default"           — ничего не совпало
 *   "d3"                   — fallback без default
 */
object SceneLineResolver {

    fun resolve(
        activity: Activity,
        day: Int,
        flags: Set<String>,
    ): String? {
        if (day <= 0) return null
        val prefix = "d$day."
        val flagSuffixes = flags
            .mapNotNull { flag ->
                val parts = flag.split('.')
                if (parts.size < 3) return@mapNotNull null
                val flagDay = parts[1].removePrefix("day").toIntOrNull() ?: return@mapNotNull null
                if (flagDay > day) return@mapNotNull null
                parts.last()
            }
            .toSet()
        if (flagSuffixes.isEmpty()) return defaultOf(activity, day)

        // Проход 1: специфичные ключи (не default), в порядке JSON.
        for ((key, value) in activity.daySceneVariants) {
            if (!key.startsWith(prefix)) continue
            val suffix = key.removePrefix(prefix)
            if (suffix == "default") continue
            if (suffix in flagSuffixes) return value
        }
        // Проход 2: default.
        return defaultOf(activity, day)
    }

    private fun defaultOf(activity: Activity, day: Int): String? =
        activity.daySceneVariants["d$day.default"]
            ?: activity.daySceneVariants["d$day"]
}
