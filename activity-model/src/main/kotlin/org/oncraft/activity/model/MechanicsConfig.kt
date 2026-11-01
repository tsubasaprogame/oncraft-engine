package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5: какие механики активны в квесте.
 *
 * ## Зачем
 *
 * До этого движок **навязывал** механики: квест получал выгорание и энергию
 * просто потому, что они есть в `statConfigId`, а `NO_SLEEP` писал `burnout`
 * напрямую, минуя конфиг. Детектив с одним инвентарём выгорал, хотя выгорание
 * ему не нужно вовсе.
 *
 * ## Три уровня, а не один флаг
 *
 * - `null` — поведение до этой фазы: всё включено, контент не трогаем;
 * - задан — перечисленные механики включаются, остальные выключаются.
 *
 * Явный список выбран вместо трёх булевых флагов намеренно: добавить
 * четвёртую механику в будущем — это значение в списке, а не новое поле
 * в каждом JSON.
 *
 * ## Почему выключенная механика — ошибка валидатора, а не тихий no-op
 *
 * Если квест пишет `ADD_RESOURCE burnout`, но выгорание выключено, молчаливое
 * «ничего не произошло» — худший исход: автор не поймёт, почему квест
 * не работает. Валидатор должен ругаться на этапе загрузки контента.
 *
 * @param enabled активные механики; `null` — все
 * @see QuestMechanics
 */
data class MechanicsConfig @JsonCreator constructor(
    @JsonProperty("enabled") val enabled: List<QuestMechanics>? = null,
) {
    /** Включена ли механика. `null`-конфиг включает всё. */
    fun isEnabled(mechanic: QuestMechanics): Boolean {
        val list = enabled ?: return true
        return mechanic in list
    }

    /** Включён ли сон (NO_SLEEP и пороги выгорания). */
    @get:JsonIgnore
    val sleepEnabled: Boolean get() = isEnabled(QuestMechanics.SLEEP)

    /** Включены ли ресурсы вообще (энергия, выгорание, кислород). */
    @get:JsonIgnore
    val resourcesEnabled: Boolean get() = isEnabled(QuestMechanics.RESOURCES)

    /** Включены ли броски кубика. */
    @get:JsonIgnore
    val diceEnabled: Boolean get() = isEnabled(QuestMechanics.DICE)

    /** Включены ли социальные действия. */
    @get:JsonIgnore
    val socialEnabled: Boolean get() = isEnabled(QuestMechanics.SOCIAL)
}

/**
 * ACTIVITY Фаза 5: перечень механик, которые можно включать и выключать.
 *
 * Значения соответствуют реальным подсистемам движка, а не абстракциям:
 * каждая отключает конкретный код, который иначе пишет в `questStats`.
 */
enum class QuestMechanics {
    /** Сон и выгорание: `NO_SLEEP`, ночная симуляция, порог сгорания. */
    SLEEP,

    /** Ресурсы: `energy`, `burnout`, кислород — всё, что тратится. */
    RESOURCES,

    /**
     * Броски кубика: `STAT_ACTION`, `ROLL_QUEST_MODE`, `ROLL_RANDOM` и
     * `RandomChance`.
     */
    DICE,

    /** Социальные действия (обман, кража, помощь, свидетель). */
    SOCIAL,
}
