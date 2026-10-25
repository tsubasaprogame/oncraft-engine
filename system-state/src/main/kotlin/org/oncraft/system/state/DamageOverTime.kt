package org.oncraft.system.state

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Длительный урон (DoT) на корабле — «горит», «кровоточит» и т.п.
 *
 * ## Зачем отдельный тип, а не поле в `ShipInstance`
 *
 * `ShipInstance` — это то, что переезжает между системами и сохраняется
 * в инвентарь. DoT — свойство **пребывания в бою**: он живёт на
 * `ShipInSpace`, потому что привязан к ходам текущего боя, а не к кораблю.
 *
 * ## Стакается ли
 *
 * **Не стакается по источнику — обновляется.** Обоснование: игрок, у которого
 * три пушки поджигают одну цель, не должен получать тройной DoT. Иначе
 * «огневой» билд превращается в единственный рабочий. Правило: новый DoT
 * **того же типа** с более сильным воздействием заменяет старый, более слабый
 * игнорируется; тики не суммируются, берётся максимум.
 *
 * Разные типы (BURN + BLEED) сосуществуют.
 *
 * ## Детерминизм
 *
 * Никакого времени внутри: только `remainingTicks`, которые убывают по ходу.
 * Порядок применения задаётся снаружи (сортировка по `targetShipId`, затем
 * по `type`), чтобы два прогона одного боя дали одинаковый результат.
 *
 * @param type тип эффекта (`BURN`, `BLEED`, `FREEZE`)
 * @param damagePerTick урон за боевой ход до редукции (щит/броня применяются)
 * @param remainingTicks сколько ходов ещё гореть; 0 = эффект исчерпан
 * @param sourceShipId кто наложил (для килл-кредита)
 * @param damageType тип урона для конвейера (`ENERGY` / `KINETIC` / ...)
 */
data class DamageOverTime @JsonCreator constructor(
    @JsonProperty("type") val type: String,
    @JsonProperty("damagePerTick") val damagePerTick: Int,
    @JsonProperty("remainingTicks") val remainingTicks: Int,
    @JsonProperty("sourceShipId") val sourceShipId: String? = null,
    @JsonProperty("damageType") val damageType: String = "UNKNOWN",
) {
    init {
        require(damagePerTick >= 0) {
            "DoT damagePerTick must be >= 0, got $damagePerTick"
        }
        require(remainingTicks >= 0) {
            "DoT remainingTicks must be >= 0, got $remainingTicks"
        }
    }

    /** Эффект исчерпан: не тикает и не должен храниться. */
    @get:JsonIgnore
    val isExpired: Boolean get() = remainingTicks <= 0 || damagePerTick <= 0

    /** Уменьшить счётчик на один боевой ход. */
    fun afterTurn(): DamageOverTime = copy(remainingTicks = remainingTicks - 1)
}
