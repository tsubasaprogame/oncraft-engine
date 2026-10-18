package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.Voice

object QuestLogBuilder {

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
        
        // Берем ТОЛЬКО текущий день
        val day = currentDay

        // Author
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

        // Compiler
        val compilerLine = CompilerLineResolver.resolve(activity, playerId, day, startedAtTick)
        if (!compilerLine.isNullOrBlank()) {
            entries += LogEntry(day, Voice.COMPILER, compilerLine)
        }

        // ЖЕСТКАЯ ЧИСТКА: убираем дубликаты по тексту и голосу
        return entries.distinctBy { "${it.voice}_${it.text.trim()}" }
    }
}
