package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5 (TD-237): стадия жизни квеста.
 *
 * Квест не должен проваливаться безвозвратно из-за опоздания: он стареет.
 * Три стадии — это ровно то, что нужно сюжетам с дедлайном.
 *
 * | Стадия | Что значит | Что меняется |
 * |---|---|---|
 * | `FRESH` | квест актуален | обычные шаги |
 * | `STALE` | просрочен, но решаем | NPC «уехал», цена выросла — другой финал |
 * | `CLOSED` | закрыт | шаги недоступны; перепройти — только через AttemptLog |
 *
 * ## Почему `stage` не в `questStats`
 *
 * `questStats` — авторская карта: контент пишет в неё свободно
 * (`SET_QUEST_STAT`/`ADD_QUEST_STAT`) и мог бы перетереть стадию.
 * Здесь же пишет только движок на границе дня.
 */
enum class QuestStage {
    FRESH,
    STALE,
    CLOSED,
    ;

    /**
     * Числовой код стадии для условий.
     *
     * Нужен, чтобы `StatAbove`/`StatBetween` могли работать со стадией
     * без нового типа условия: `0` = FRESH, `1` = STALE, `2` = CLOSED.
     * Одно поле, один механизм.
     */
    @get:JsonIgnore
    val code: Int
        get() = ordinal

    companion object {
        /** Стадия по кодовому числу; неизвестное значение → `FRESH`. */
        fun fromCode(code: Int): QuestStage =
            entries.firstOrNull { it.code == code } ?: FRESH
    }
}

/**
 * ACTIVITY Фаза 5 (TD-237): правила старения квеста.
 *
 * Объявляются в JSON активности, а не хардкодятся: два квеста с разными
 * дедлайнами — это две разные записи данных, а не две ветки в коде.
 *
 * @param freshDays сколько дней после старта квест остаётся `FRESH`
 * @param staleDays сколько дней он остаётся `STALE` до `CLOSED`
 */
data class StageRules @JsonCreator constructor(
    @JsonProperty("freshDays") val freshDays: Int = 0,
    @JsonProperty("staleDays") val staleDays: Int = 0,
) {
    init {
        require(freshDays >= 0) { "StageRules.freshDays must be >= 0" }
        require(staleDays >= 0) { "StageRules.staleDays must be >= 0" }
    }

    /**
     * Стадия для квеста, идущего [elapsedDays] дней.
     *
     * Семантика границ: `freshDays = 2` означает, что дни 0 и 1 ещё `FRESH`,
     * а день 2 — уже `STALE`. То есть порог — «сколько полных дней прошло»,
     * а не «какой сейчас номер дня»: так формула не зависит от того,
     * нумеруются ли дни с 0 или с 1.
     *
     * `staleDays = 0` — квест закрывается сразу по истечении `freshDays`:
     * «не успел — провалил» без промежуточной стадии. Законный сценарий.
     */
    fun stageAt(elapsedDays: Int): QuestStage = when {
        // Пустые правила — «не стареть». Без этой ветки freshDays=0/staleDays=0
        // дал бы CLOSED на любой день: 0 < 0 ложно, 0 < 0 ложно → CLOSED.
        // Квест без объявленных правил обязан вести себя как до TD-237.
        !isEnabled -> QuestStage.FRESH
        elapsedDays < freshDays -> QuestStage.FRESH
        elapsedDays < freshDays + staleDays -> QuestStage.STALE
        else -> QuestStage.CLOSED
    }

    /** Настроено ли старение вообще. Без правил квест всегда `FRESH`. */
    @get:JsonIgnore
    val isEnabled: Boolean get() = freshDays > 0 || staleDays > 0
}
