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
 * @param sequenceLength если > 0 — ввод последовательности ровно такой длины,
 *   а не сплошной строки (Эдельвейс: 2-3-1-2; Парк: четыре цвета)
 */
data class InputSpec @JsonCreator constructor(
    @JsonProperty("stat") val stat: String,
    @JsonProperty("prompt") val prompt: String = "",
    @JsonProperty("numeric") val numeric: Boolean = false,
    @JsonProperty("maxLength") val maxLength: Int = 0,
    @JsonProperty("sequenceLength") val sequenceLength: Int = 0,
) {
    init {
        require(stat.isNotBlank()) { "InputSpec.stat must not be blank" }
        require(maxLength >= 0) { "InputSpec.maxLength must be >= 0" }
        require(sequenceLength >= 0) { "InputSpec.sequenceLength must be >= 0" }
    }

    /** Ввод — последовательность фиксированной длины, а не сплошная строка. */
    @get:com.fasterxml.jackson.annotation.JsonIgnore
    val isSequence: Boolean get() = sequenceLength > 0

    /**
     * Привести введённое значение к виду, в котором оно хранится.
     *
     * Для `numeric`: нечисловой ввод → `null` (не пишем мусор в `questStats`).
     * Для текста: обрезка до `maxLength`, если он задан.
     * Для последовательности: неверная длина и разделители → `null`,
     * а элементы склеиваются в канонический вид `"2-3-1-2"` — так одна
     * и та же последовательность не зависит от того, ввёл игрок `2312`
     * или `2 3 1 2`.
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (isSequence) return normalizeSequence(trimmed)
        if (numeric) {
            return if (trimmed.toIntOrNull() != null) trimmed else null
        }
        return if (maxLength > 0) trimmed.take(maxLength) else trimmed
    }

    /**
     * Канонизировать последовательность.
     *
     * Разделители (пробелы, запятые, дефисы, точки) считаются эквивалентными:
     * игрок не должен провалить головоломку из-за того, что поставил запятую
     * вместо пробела. Количество элементов обязано совпасть с
     * [sequenceLength], иначе — `null`.
     */
    private fun normalizeSequence(raw: String): String? {
        val parts = raw.split(SEQUENCE_DELIMITERS).filter { it.isNotBlank() }
        if (parts.size != sequenceLength) return null
        return parts.joinToString("-")
    }

    companion object {
        /** Разделители элементов последовательности. */
        val SEQUENCE_DELIMITERS: Regex = Regex("[\\s,\\-.;:>→]+")
    }
}
