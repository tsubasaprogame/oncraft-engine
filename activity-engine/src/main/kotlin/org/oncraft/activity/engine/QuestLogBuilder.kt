package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.Voice

/**
 * Сборка лога квеста для текущего дня.
 *
 * Pure function. Без состояния, без Compose, без PlayerEngine.
 * Использует резолверы (AuthorLineResolver, CustomerLineResolver,
 * CompilerLineResolver) — они тоже pure.
 *
 * Реконструкция флагов:
 *   Резолверы получают `flag` или `context`, разрешённый ДО дня N.
 *   AuthorLineResolver.extractFlag(flags, day) — сканирует дни < day.
 *   CustomerLineResolver.extractContext(flags, day) — аналогично.
 *   Значит для каждого дня N передаём полный `flags`, а day=N фильтрует.
 *
 * Mode:
 *   author_mode берётся из ActiveActivity.questMode. Если null — fallback
 *   "author_truth" (нейтральный, не вводит в заблуждение при отладке).
 *
 * Compiler:
 *   Резолвер сам решает, на каком дне (3 или 4) выдавать реплику.
 *   В цикле вызывается на каждый день, возвращает null на остальных.
 *   Одна реплика за квест — гарантируется внутри резолвера.
 *
 * Возвращает List<LogEntry>, отсортированный по (day, voice.ordinal).
 */
object QuestLogBuilder {

    /**
     * @param activity        квест
     * @param flags           полный набор флагов игрока (Set<String>)
     * @param questMode       questMode из ActiveActivity ("author_lies" / "author_truth" / null)
     * @param playerId        id игрока (для Compiler seed)
     * @param startedAtTick   тик старта квеста (для Compiler seed)
     * @param currentDay      текущий день (1..N). Лог показывает дни 1..currentDay
     *
     * @return строки лога. Пустой список — если квест без голосов.
     */
    fun build(
        activity: Activity,
        flags: Set<String>,
        questMode: String?,
        playerId: String,
        startedAtTick: Long,
        currentDay: Int
    ): List<LogEntry> {
        if (currentDay < 1) return emptyList()

        val mode = questMode ?: "author_truth"
        val entries = mutableListOf<LogEntry>()

        for (day in 1..currentDay) {
            // 1. Подсказка системы (раз в день, детерминированно)
            val tips = activity.tips
            if (tips.isNotEmpty()) {
                val tipIndex = kotlin.math.abs((playerId.hashCode() + day * 31)) % tips.size
                val tip = tips[tipIndex]
                entries += LogEntry(day, Voice.SYSTEM, tip)
            }

            // 2. Author
            val flag = AuthorLineResolver.extractFlag(flags, day)
            val authorLine = AuthorLineResolver.resolve(activity, day, mode, flag)
            if (!authorLine.isNullOrBlank()) {
                entries += LogEntry(day, Voice.AUTHOR, authorLine)
            }

            // Customer
            val context = CustomerLineResolver.extractContext(flags, day)
            val customerLine = CustomerLineResolver.resolve(activity, day, context)
            if (!customerLine.isNullOrBlank()) {
                entries += LogEntry(day, Voice.CUSTOMER, customerLine)
            }

            // Compiler — резолвер сам решает, выдавать ли на этом дне
            val compilerLine = CompilerLineResolver.resolve(
                activity, playerId, day, startedAtTick
            )
            if (!compilerLine.isNullOrBlank()) {
                entries += LogEntry(day, Voice.COMPILER, compilerLine)
            }
        }

        return entries.filter {
            it.voice == Voice.AUTHOR || it.voice == Voice.CUSTOMER || it.voice == Voice.COMPILER
        }.sortedWith(compareBy({ it.day }, { it.voice.ordinal }))
    }
}
