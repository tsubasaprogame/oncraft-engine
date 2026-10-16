package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity

/**
 * TD-22-customer: resolve customer-строки для дня.
 *
 * Customer комментирует ИГРОВЫЕ решения, не моральные.
 * extractContext ищет контекстный флаг (alloc, submit, contact_plus, ...)
 * по предыдущим дням. resolve строит 3 ключа: d{day}.{context} → d{day}.default → d{day}.
 */
object CustomerLineResolver {

    /**
     * Извлекает контекст для Customer.
     *
     * Ищем последний не-moral флаг из corelib.day*.{...}.
     * Моральные (honest/lied/silent) игнорируем — они для Author.
     * Идём с day-1 (не смотрим текущий день).
     * Если несколько — берём последний по сортировке (детерминированно).
     */
    fun extractContext(flags: Set<String>, day: Int, prefix: String = "corelib"): String? {
        if (day <= 0) return null
        val moralFlags = setOf("honest", "lied", "silent")
        for (d in (day - 1) downTo 1) {
            val tag = "$prefix.day$d."
            val candidates = flags.filter {
                it.startsWith(tag) && it.substringAfterLast(".") !in moralFlags
            }
            if (candidates.isNotEmpty()) {
                return candidates.sorted().last().substringAfterLast(".")
            }
        }
        return null
    }

    /**
     * Резолвит customer-строку по дню и контексту.
     * Приоритет: d{day}.{context} → d{day}.default → d{day}.
     */
    fun resolve(activity: Activity, day: Int, context: String?): String? {
        if (day <= 0) return null
        val keys = buildList {
            if (!context.isNullOrBlank()) add("d$day.$context")
            add("d$day.default")
            add("d$day")
        }
        return keys.firstNotNullOfOrNull { activity.customerLines[it] }
    }
}
