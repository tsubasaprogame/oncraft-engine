package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-22-quest-corelib: resolve author-строки для дня.
 *
 * Author видит только флаг игрока (lied/helped/silent) в логе, не душу.
 * Режим author_mode (lies/truth) — один ролл на квест, скрыт от игрока.
 *
 * Приоритет ключей:
 *   d{day}.{mode}.{flag}  → самый точный
 *   d{day}.{mode}         → flag не важен
 *   d{day}.{flag}         → mode не важен
 *   d{day}.default
 *   d{day}
 */
object AuthorLineResolver {

    fun resolve(
        activity: Activity,
        day: Int,
        mode: String?,
        flag: String?,
    ): String? {
        if (day <= 0) return null
        val keys = buildList {
            if (!mode.isNullOrBlank() && !flag.isNullOrBlank()) add("d$day.$mode.$flag")
            if (!mode.isNullOrBlank()) add("d$day.$mode")
            if (!flag.isNullOrBlank()) add("d$day.$flag")
            add("d$day.default")
            add("d$day")
        }
        return keys.firstNotNullOfOrNull { activity.authorLines[it] }
    }

    /**
     * Извлечь флаг для дня из PlayerState.flags.
     * Формат: "{prefix}.day{N}.{flag}". Возвращает последний сегмент.
     * Если несколько — берётся первый (порядок Set не важен, ставится один на день).
     */
    fun extractFlag(flags: Set<String>, day: Int, prefix: String = "corelib"): String? {
        if (day <= 0) return null
        val tag = "$prefix.day$day."
        return flags.firstOrNull { it.startsWith(tag) }?.substringAfterLast(".")
    }
}
