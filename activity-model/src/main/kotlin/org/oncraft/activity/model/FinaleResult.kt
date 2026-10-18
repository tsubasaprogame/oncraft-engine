package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Результат прохождения квеста (финал).
 *
 * 7 типов финалов, определяемых по questStats + burnout + flags.
 *
 * Приоритет (от высшего к низшему):
 *   BURNED_OUT → OWN → TOGETHER → CRACKED → ALMOST → ITEM_FAIL → DEAD_ENGINE
 */
enum class FinaleType {
    TOGETHER,       // Вместе — все сдали, никто не врал
    CRACKED,        // С трещиной — сдали, но кто-то врал
    ALMOST,         // Почти — Σ близко к порогу, но не хватило
    ITEM_FAIL,      // Провал по предмету — минимальный параметр < 25
    DEAD_ENGINE,    // Мёртвый движок — заказчик ушёл, тишина
    BURNED_OUT,     // Сгорел — burnout > 100
    OWN             // Свой — один, выгорел, но дошёл
}

/**
 * Итоговый результат прохождения квеста.
 *
 * @param type        тип финала
 * @param title       заголовок для UI
 * @param text        текст-эпилог (1-2 абзаца)
 * @param isSuccess   сдал ли игрок квест (позитивный финал)
 */
data class FinaleResult(
    val type: FinaleType,
    val title: String,
    val text: String,
    val isSuccess: Boolean,
    val details: String? = null
)
