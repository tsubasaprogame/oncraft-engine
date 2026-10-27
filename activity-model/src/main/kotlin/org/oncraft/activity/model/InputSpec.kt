package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5: описание поля ввода на шаге.
 *
 * Ввод — это **не** Action. Action мутирует состояние в момент `onComplete`,
 * а здесь значение приходит от игрока *до* выбора и обязано быть видно
 * условиям этого же шага (`StringEquals` в `Choice.condition`).
 *
 * ## Число или текст
 *
 * Одно поле обслуживает оба случая:
 *  - `numeric = true` — UI рисует цифровую клавиатуру, значение кладётся
 *    в `questStats` (Int), где уже работают `StatBetween`/`StatAbove`;
 *  - `numeric = false` — свободный текст в `stringStats`.
 *
 * Разделение важно: кодировать «3060» в строку значило бы завести второй
 * способ сравнивать числа, и LLM генерировала бы то один, то другой.
 *
 * @param stat ключ, под которым значение попадёт в `questStats`/`stringStats`
 * @param prompt подпись над полем («Пароль», «Код замка»)
 * @param numeric цифровой ввод вместо текстового
 * @param maxLength предел длины (0 = без ограничения); защита от вставки
 *   мегабайта текста в сейв
 */
data class InputSpec @JsonCreator constructor(
    @JsonProperty("stat") val stat: String,
    @JsonProperty("prompt") val prompt: String = "",
    @JsonProperty("numeric") val numeric: Boolean = false,
    @JsonProperty("maxLength") val maxLength: Int = 0,
) {
    init {
        require(stat.isNotBlank()) { "InputSpec.stat must not be blank" }
        require(maxLength >= 0) { "InputSpec.maxLength must be >= 0" }
    }

    /**
     * Привести введённое значение к виду, в котором оно хранится.
     *
     * Для `numeric`: нечисловой ввод → `null` (не пишем мусор в `questStats`).
     * Для текста: обрезка до `maxLength`, если он задан.
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (numeric) {
            return if (trimmed.toIntOrNull() != null) trimmed else null
        }
        return if (maxLength > 0) trimmed.take(maxLength) else trimmed
    }
}
