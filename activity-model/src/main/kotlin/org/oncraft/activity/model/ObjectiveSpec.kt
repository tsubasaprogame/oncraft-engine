package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5 (TD-237): цель шага — то, что видит игрок над сценой.
 *
 * ## Почему это не логика
 *
 * `ObjectiveSpec` **не участвует в проверке**. Логика живёт в
 * `Step.condition` / `Step.nextCondition`. Здесь — только отображение:
 * «Цель: поговорить с капитаном».
 *
 * Без такого разделения пришлось бы держать два источника правды, и они
 * разошлись бы при первой же правке контента: поправили условие, забыли
 * текст — игрок видит одно, а квест требует другого.
 *
 * Если `objective == null`, UI рисует цель из `condition` (fallback).
 * Если заданы оба и типы расходятся — валидатор даёт **warning**:
 * текст может быть вольным, это не ошибка.
 *
 * @param type категория цели для UI
 * @param target id цели (NPC, предмет, локация)
 * @param count сколько нужно (для KILL/DELIVER)
 * @param text переопределить формулировку целиком
 */
data class ObjectiveSpec @JsonCreator constructor(
    @JsonProperty("type") val type: ObjectiveType = ObjectiveType.NONE,
    @JsonProperty("target") val target: String? = null,
    @JsonProperty("count") val count: Int = 1,
    @JsonProperty("text") val text: String? = null,
) {
    init {
        require(count >= 0) { "ObjectiveSpec.count must be >= 0" }
    }

    /** Есть ли что показывать игроку. */
    @get:JsonIgnore
    val hasText: Boolean get() = !text.isNullOrBlank()
}

/**
 * ACTIVITY Фаза 5: тип цели шага.
 *
 * Намеренно **не** совпадает с `ConditionType` один-к-одному и не заменяет
 * его: это словарь для UI, а не список проверок. `SCAN` и `SURVIVE`
 * в условиях пока нет вовсе — они для целей, которые проверяются иначе.
 */
enum class ObjectiveType {
    NONE,

    /** Поговорить с NPC. */
    TALK_TO,

    /** Убить N кораблей/существ. */
    KILL,

    /** Доставить предмет. */
    DELIVER,

    /** Посетить локацию. */
    VISIT,

    /** Просканировать что-то. */
    SCAN,

    /** Продержаться N ходов/дней. */
    SURVIVE,
}
