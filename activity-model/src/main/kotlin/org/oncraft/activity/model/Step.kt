package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: атомарный шаг Activity.
 *
 * - condition: что должно произойти.
 * - onComplete: что применить при завершении.
 * - choices: если есть — Step ждёт выбора игрока (UI).
 * - nextStepId: null — конец Activity.
 */
data class Step @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("condition") val condition: Condition,
    @JsonProperty("onComplete") val onComplete: List<Action> = emptyList(),
    @JsonProperty("choices") val choices: List<Choice> = emptyList(),
    @JsonProperty("nextStepId") val nextStepId: String? = null,
    // TD-22-quest-corelib: день для author-line резолва. 0 = не привязан.
    @JsonProperty("day") val day: Int = 0,
    // TD-22-quest-corelib: сценографический текст для активного шага (заменяет describeCondition).
    @JsonProperty("sceneText") val sceneText: String? = null,
    // TD-118 Фаза 2: фаза дня (MORNING/EVENING/SLEEP/FORK/FINALE/NEUTRAL).
    @JsonProperty("phase") val phase: StepPhase? = null,
    /**
     * ACTIVITY Фаза 4a: картинка шага.
     *
     * Значение — `id` из `content/images/manifest.json` (например
     * `corelib/screen_d0_prologue`), а не путь к файлу: путь живёт в манифесте,
     * чтобы переименование не ломало контент молча.
     *
     * `null` — панель IMAGE покажет placeholder или скроется (решает UI).
     * Валидатор проверяет, что непустой `imageId` есть в манифесте.
     */
    @JsonProperty("imageId") val imageId: String? = null,
    /**
     * ACTIVITY Фаза 5: условие автоперехода на [nextStepId].
     *
     * Без него единственный ветвитель — игрок (`Choice`). Мир не мог
     * повернуть квест сам: «есть предмет X → шаг Y, иначе Z» выразить
     * было нечем (Ксенолог — выиграл/проиграл в игру акабосов,
     * Легкая работа — профессор жив/мёртв).
     *
     * Оценивается в момент завершения шага, на свежем состоянии — то есть
     * уже после `onComplete`, иначе флаг, поставленный самим шагом, был бы
     * невиден (типичная ловушка «условие читает то, что ещё не записано»).
     *
     * `null` — старое поведение: переход по `nextStepId` безусловен.
     */
    @JsonProperty("nextCondition") val nextCondition: FinaleCondition? = null,
    /**
     * ACTIVITY Фаза 5: куда идти, если [nextCondition] ложно.
     *
     * `null` + ложное условие → шаг не продвигается (_остаётся текущим_).
     * Это осознанно: автор, забывший ветку «иначе», должен это заметить,
     * а не получить молчаливый переход в никуда.
     */
    @JsonProperty("nextOnFalse") val nextOnFalse: String? = null,
) {
    init {
        require(id.isNotBlank()) { "Step.id must not be blank" }
    }

    @get:JsonIgnore
    val hasChoices: Boolean get() = choices.isNotEmpty()

    @get:JsonIgnore
    val isTerminal: Boolean get() = nextStepId == null && choices.isEmpty()

    /** ACTIVITY Фаза 5: есть ли условный автопереход. */
    @get:JsonIgnore
    val hasConditionalTransition: Boolean get() = nextCondition != null

    /**
     * Найти choice по id.
     */
    fun choiceById(choiceId: String): Choice? = choices.find { it.id == choiceId }
}
