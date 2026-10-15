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
     * Извлекает "моральный" флаг (honest/lied/silent) из flags.
     *
     * Логика: автор-строка дня N комментирует ВЫБОР игрока на предыдущем дне.
     * Поэтому сканируем ВСЕ corelib.day*.{honest|lied|silent} и берём самый
     * поздний найденный. Non-moral флаги (safe, alloc, contact_plus) игнорируются.
     */
    fun extractFlag(flags: Set<String>, day: Int, prefix: String = "corelib"): String? {
        if (day <= 0) return null
        val moralFlags = setOf("honest", "lied", "silent")
        for (d in day downTo 1) {
            val tag = "$prefix.day$d."
            flags.firstOrNull { it.startsWith(tag) && it.substringAfterLast(".") in moralFlags }?.let {
                return it.substringAfterLast(".")
            }
        }
        return null
    }
}
