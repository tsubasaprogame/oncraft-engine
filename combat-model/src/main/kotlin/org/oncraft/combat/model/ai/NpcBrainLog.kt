package org.oncraft.combat.model.ai

/**
 * TD-81: минимальный debug-логгер Utility AI (top-3 considerations).
 *
 * Пишет в stdout, с возможностью отключить/перехватить (тесты).
 * (Ранее упоминавшийся NpcDebugLog из slices-session удалён в TD-79b — здесь
 *  собственный лёгкий приёмник, без межмодульной зависимости.)
 */
object NpcBrainLog {

    /** Глобальный выключатель. */
    @Volatile
    var enabled: Boolean = true

    /** Перехватчик (тесты/файл); null → println. */
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun log(line: String) {
        if (!enabled) return
        val s = sink
        if (s != null) s(line) else println(line)
    }
}
