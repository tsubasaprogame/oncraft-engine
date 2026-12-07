package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.stat.model.StatId

/**
 * Вариант сна на конец дня.
 *
 * Поля покрывают 4 опции corelib: Рано / Норма / Поздно / Без сна.
 *
 * extraActionHalf  — даёт половинное второе действие (Поздно)
 * extraActionFull  — даёт полное второе действие (Без сна, если ролл успешен)
 * requiresRoll     — true для "Без сна": ролл проверяется движком
 * rollStat         — по какому параметру ролл (обычно STABILITY)
 * rollBonusDivisor — делитель параметра в формуле (2 = 🛡/2)
 * rollThreshold    — итоговый порог ролла (20 = d20 + 🛡/2 >= 20)
 * burnoutGain      — сколько 🔥 добавит ночь
 * failureEnergy    — энергия завтра при провале ролла (только при requiresRoll)
 */
data class SleepOption(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("energyTomorrow") val energyTomorrow: Int,
    @JsonProperty("extraActionHalf") val extraActionHalf: Boolean = false,
    @JsonProperty("extraActionFull") val extraActionFull: Boolean = false,
    @JsonProperty("requiresRoll") val requiresRoll: Boolean = false,
    @JsonProperty("rollStat") val rollStat: StatId? = null,
    @JsonProperty("rollBonusDivisor") val rollBonusDivisor: Int = 2,
    @JsonProperty("rollThreshold") val rollThreshold: Int = 20,
    @JsonProperty("burnoutGain") val burnoutGain: Int = 0,
    @JsonProperty("failureEnergy") val failureEnergy: Int? = null,
    @JsonProperty("displayOrder") val displayOrder: Int = 1
)
