package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.Voice

/**
 * TD-163: сборка лога голосов (author / customer / compiler) для ТЕКУЩЕГО ШАГА.
 *
 * Раньше резолв шёл по дню, поэтому одна и та же реплика n0de повторялась
 * в каждом окне дня (d1_morning → d1_sleep → d1_evening → d1_night — четыре окна,
 * один и тот же `d1.default`). Теперь ключ включает шаг.
 *
 * Приоритет ключей (author):
 *   {stepId}.{mode}.{flag} → {stepId}.{mode} → {stepId}.{flag} → {stepId}.default → {stepId}
 *   → d{day}.{mode}.{flag} → d{day}.{mode} → d{day}.{flag} → d{day}.default → d{day}
 *
 * Fallback на старые ключи `d{day}.*` сохранён осознанно: контент мигрирует
 * постепенно, и квест без step-ключей продолжает работать.
 *
 * customer: {stepId}.{context} → {stepId}.default → {stepId} → d{day}.{context} → d{day}.default → d{day}
 *
 * TD-163b: dedupe по тексту без учёта голоса — одна и та же фраза не должна
 * звучать дважды подряд даже от разных голосов (n0de из sceneText и n0de
 * из authorLines ранее смешивались именно так).
 */
object QuestLogBuilder {

    fun build(
        activity: Activity,
        flags: Set<String>,
        questMode: String?,
        playerId: String,
        startedAtTick: Long,
        currentDay: Int,
        stepId: String? = null,
    ): List<LogEntry> {
        if (currentDay < 1) return emptyList()

        val mode = questMode ?: "author_truth"
        val entries = mutableListOf<LogEntry>()
        val day = currentDay
        val stepPrefix = stepId?.takeIf { it.isNotBlank() }

        // Author
        val flag = AuthorLineResolver.extractFlag(flags, day)
        val authorLine = resolveAuthor(activity, day, mode, flag, stepPrefix)
        if (!authorLine.isNullOrBlank()) {
            entries += LogEntry(day, Voice.AUTHOR, authorLine)
        }

        // Customer
        val context = CustomerLineResolver.extractContext(flags, day)
        val customerLine = resolveCustomer(activity, day, context, stepPrefix)
        if (!customerLine.isNullOrBlank()) {
            entries += LogEntry(day, Voice.CUSTOMER, customerLine)
        }

        // Compiler — только день 3, одна реплика за партию (TD-22-compiler).
        val compilerLine = CompilerLineResolver.resolve(activity, playerId, day, startedAtTick)
        if (!compilerLine.isNullOrBlank()) {
            entries += LogEntry(day, Voice.COMPILER, compilerLine)
        }

        return entries.distinctBy { "${it.voice}_${it.text.trim()}" }
    }

    /**
     * TD-163b: отфильтровать из лога всё, что уже прозвучало в sceneText
     * или уже такое же по тексту. sceneText — источник реплик n0de в сцене,
     * поэтому author-строка с тем же текстом не дублируется.
     */
    fun withoutDuplicatesOf(entries: List<LogEntry>, sceneText: String?): List<LogEntry> {
        val scene = sceneText?.trim().orEmpty()
        val seen = linkedSetOf<String>()
        if (scene.isNotEmpty()) seen += scene
        return entries.filter { seen.add(it.text.trim()) }
    }

    /** TD-163: author с приоритетом step-ключей, затем day-ключи (legacy). */
    private fun resolveAuthor(
        activity: Activity,
        day: Int,
        mode: String,
        flag: String?,
        stepId: String?,
    ): String? {
        val keys = buildList {
            if (stepId != null) {
                if (!flag.isNullOrBlank()) add("$stepId.$mode.$flag")
                add("$stepId.$mode")
                if (!flag.isNullOrBlank()) add("$stepId.$flag")
                add("$stepId.default")
                add(stepId)
            }
            if (!flag.isNullOrBlank()) add("d$day.$mode.$flag")
            add("d$day.$mode")
            if (!flag.isNullOrBlank()) add("d$day.$flag")
            add("d$day.default")
            add("d$day")
        }
        return keys.firstNotNullOfOrNull { activity.authorLines[it] }
    }

    /** TD-163: customer с приоритетом step-ключей, затем day-ключи (legacy). */
    private fun resolveCustomer(
        activity: Activity,
        day: Int,
        context: String?,
        stepId: String?,
    ): String? {
        val keys = buildList {
            if (stepId != null) {
                if (!context.isNullOrBlank()) add("$stepId.$context")
                add("$stepId.default")
                add(stepId)
            }
            if (!context.isNullOrBlank()) add("d$day.$context")
            add("d$day.default")
            add("d$day")
        }
        return keys.firstNotNullOfOrNull { activity.customerLines[it] }
    }
}
