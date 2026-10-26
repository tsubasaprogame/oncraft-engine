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
    @JsonProperty("imageId") val imageId: String? = null
) {
    init {
        require(id.isNotBlank()) { "Step.id must not be blank" }
    }

    @get:JsonIgnore
    val hasChoices: Boolean get() = choices.isNotEmpty()

    @get:JsonIgnore
    val isTerminal: Boolean get() = nextStepId == null && choices.isEmpty()

    /**
     * Найти choice по id.
     */
    fun choiceById(choiceId: String): Choice? = choices.find { it.id == choiceId }
}
