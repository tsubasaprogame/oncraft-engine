package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-22-customer: resolve customer-строки для дня.
 *
 * Параллельный резолвер с той же логикой fallback,
 * но читает из customerLines (ключи те же: d{day}, d{day}.{mode}, ...).
 */
object CustomerLineResolver {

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
        return keys.firstNotNullOfOrNull { activity.customerLines[it] }
    }

    /**
     * Извлекает "моральный" флаг (honest/lied/silent) из flags.
     * Сканирует все corelib.day*.{honest|lied|silent} и берёт самый поздний.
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
