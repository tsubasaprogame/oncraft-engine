package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Способ применить модификатор стата.
 *
 * Введено в INVENTORY-ROADMAP шаг 1: до этого `ModuleBlueprint.stats: Map<String, Int>`
 * не различал суммирование и перекрытие, из-за чего `ShipStatsRecomputer` суммировал,
 * а `ItemResolver.mergedStats` перекрывал — два разных правила в одном конвейере.
 *
 * Порядок разрешения всегда фиксирован: [ADD] → [PERCENT] → [OVERRIDE].
 */
enum class StatOp {
    /** Прибавить к накопленному значению. Историческая семантика `stats`-мапы. */
    ADD,

    /** Процент от значения после всех [ADD]. `10` = +10%. */
    PERCENT,

    /** Перекрыть итог целиком. Последний по порядку список выигрывает. */
    OVERRIDE,
}

/**
 * Один модификатор стата корабля от конкретного источника (модуля, эффекта, скилла).
 *
 * @param sourceId кто даёт модификатор — `moduleId`, `skillId`, `effectId`
 * @param target имя характеристики (`speed`, `maxHullHp`, `damageReduction`, …)
 * @param op способ применения
 * @param value величина; для [StatOp.PERCENT] — проценты
 */
data class StatModifier(
    @JsonProperty("sourceId") val sourceId: String,
    @JsonProperty("target") val target: String,
    @JsonProperty("op") val op: StatOp = StatOp.ADD,
    @JsonProperty("value") val value: Int,
) {
    init {
        require(target.isNotBlank()) { "StatModifier.target must not be blank" }
        require(sourceId.isNotBlank()) { "StatModifier.sourceId must not be blank" }
    }

    /** Значение как Double — для расчётного конвейера. */
    val asDouble: Double get() = value.toDouble()
}
