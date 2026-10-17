package org.oncraft.activity.model

/**
 * Строка лога квеста.
 *
 * Immutable. Собирается QuestLogBuilder'ом из резолверов, читается UI.
 *
 * @param day    номер дня (1..N)
 * @param voice  голос: AUTHOR / CUSTOMER / COMPILER
 * @param text   текст реплики (уже разрешённый)
 */
data class LogEntry(
    val day: Int,
    val voice: Voice,
    val text: String
)

/**
 * Голос реплики. Порядок ordinal определяет порядок отображения
 * внутри одного дня: system → author → customer → compiler.
 */
enum class Voice {
    SYSTEM,
    AUTHOR,
    CUSTOMER,
    COMPILER
}
