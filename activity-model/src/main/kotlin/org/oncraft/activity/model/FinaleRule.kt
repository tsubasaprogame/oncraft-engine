package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 3: правило финала из JSON.
 *
 * Заменяет захардкоженную цепочку `if` в `FinaleResolver`. Резолвер
 * сортирует правила по [priority] **по убыванию** и берёт первое, чьё
 * [condition] истинно. Поэтому порядок в JSON не важен — важен приоритет.
 *
 * @param id идентификатор правила (для отладки и тестов)
 * @param priority чем больше, тем раньше проверяется. Иерархия corelib:
 *   BURNED_OUT 100 > OWN 90 > TOGETHER 80 > CRACKED 70 > ALMOST 60 >
 *   ITEM_FAIL 50 > DEAD_ENGINE 0
 * @param condition исполняемое условие (см. [FinaleCondition])
 * @param outcome текст и признак успеха
 * @param finaleType тип финала для UI-иконок и `FinaleResult.type`.
 *   Может быть `null` для новых финалов, которых нет в enum —
 *   тогда резолвер поставит [FinaleType.DEAD_ENGINE] как безопасный
 *   дефолт, а текст возьмёт из [outcome].
 */
data class FinaleRule @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("priority") val priority: Int,
    @JsonProperty("condition") val condition: FinaleCondition,
    @JsonProperty("outcome") val outcome: FinaleOutcome,
    @JsonProperty("finaleType") val finaleType: FinaleType? = null,
)

/**
 * Текст финала.
 *
 * @param title заголовок для UI ("Сгорел", "Вместе")
 * @param text тело (1-2 предложения)
 * @param isSuccess успешен ли исход
 */
data class FinaleOutcome @JsonCreator constructor(
    @JsonProperty("title") val title: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("isSuccess") val isSuccess: Boolean = false,
)
