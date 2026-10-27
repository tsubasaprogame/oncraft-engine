package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: активная Activity у конкретного игрока.
 * Хранится в PlayerState.activities.active.
 */
data class ActiveActivity @JsonCreator constructor(
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("currentStepId") val currentStepId: String,
    @JsonProperty("progress") val progress: Int = 0,
    @JsonProperty("startedAtTick") val startedAtTick: Long = 0L,
    @JsonProperty("registryVersion") val registryVersion: Int = 1,
    @JsonProperty("tracked") val tracked: Boolean = false,
    @JsonProperty("readyToTurnIn") val readyToTurnIn: Boolean = false,
    // TD-22-quest-corelib: прогресс квестовых шагов (напр. "stability" → 5).
    @JsonProperty("questStats") val questStats: Map<String, Int> = emptyMap(),
    @JsonProperty("questMode") val questMode: String? = null,
    // TD-119: прогресс ботов в social-действиях.
    @JsonProperty("botStats") val botStats: Map<String, Map<String, Int>> = emptyMap(),
    // TD-122: счётчик ночей без сна
    @JsonProperty("noSleepNights") val noSleepNights: Int = 0,
    // TD-122: можно ли получить вечернее действие (зависит от ролла stability при "Без сна")
    @JsonProperty("canDoEvening") val canDoEvening: Boolean = true,
    // TD-123: сообщение о результате NO_SLEEP (успех/провал ролла)
    @JsonProperty("lastMessage") val lastMessage: String? = null,
    // TD-200: единый живой лог (игрок / боты / система / рассказчик).
    // Заменил botActionsLog: List<String> — строки больше не склеиваются вручную.
    @JsonProperty("chatLog") val chatLog: List<ChatMessage> = emptyList(),
    // Легаси-поле: только для чтения старых сейвов. Новый код его НЕ пишет.
    @JsonProperty("botActionsLog", access = JsonProperty.Access.READ_ONLY)
    val legacyBotActionsLog: List<String> = emptyList(),
    // TD-170: уже использованные фразы соцдействий — чтобы не повторяться.
    @JsonProperty("usedSocialPhrases") val usedSocialPhrases: Set<String> = emptySet(),
    /**
     * ACTIVITY Фаза 5: сколько раз игрок входил в каждый шаг.
     *
     * Зачем отдельный счётчик, если есть `questStats`: автор квеста может
     * свободно писать в `questStats` (SET_QUEST_STAT/ADD_QUEST_STAT) и
     * случайно перетереть счётчик посещений. Здесь же пишет только движок,
     * при входе в шаг, — перетереть неоткуда.
     *
     * Нужен для циклов и повторов SR2: «вернись и попробуй снова»,
     * «ты уже был здесь», «на третий раз откроется» (Борзухан — капкан,
     * Лабиринт — тупики, Ксенолог — три вопроса про диски).
     *
     * `emptyMap()` — поведение до этой фазы: старые сейвы читаются без миграции.
     */
    @JsonProperty("visitedCounts") val visitedCounts: Map<String, Int> = emptyMap(),
    /**
     * ACTIVITY Фаза 5: строковые статы квеста.
     *
     * Зачем отдельная карта, а не `questStats`: пароли и коды — текст
     * («Сим-сим, откройся», «пятёрка»), а кодировать строку в число значит
     * получить нечитаемый контент и LLM начнёт ошибаться при генерации.
     *
     * Числовые коды («8», «3060») вводить сюда НЕ нужно — их место
     * в `questStats`, там уже работают `StatBetween` и сравнение.
     *
     * `emptyMap()` — поведение до этой фазы: старые сейвы читаются без миграции.
     */
    @JsonProperty("stringStats") val stringStats: Map<String, String> = emptyMap(),
    /**
     * ACTIVITY Фаза 5 (TD-237): стадия жизни квеста.
     *
     * Живёт здесь, а не в `questStats`: в `questStats` пишет и автор
     * квеста через `SET_QUEST_STAT`, и стадию можно было бы перетереть
     * из JSON. Здесь пишет только движок на границе дня.
     *
     * `FRESH` по умолчанию — поведение до этой фазы: старые сейвы
     * читаются без миграции и ведут себя как раньше.
     */
    @JsonProperty("stage") val stage: QuestStage = QuestStage.FRESH,
    /**
     * Тик, на котором стадия сменилась в последний раз.
     *
     * Нужен UI, чтобы показать «срок истекает» и чтобы отличить
     * «стадия только что сменилась» от «висит в STALE третий день».
     */
    @JsonProperty("stageChangedAtTick") val stageChangedAtTick: Long = 0L,
) {
    init {
        require(activityId.isNotBlank()) { "ActiveActivity.activityId must not be blank" }
        require(currentStepId.isNotBlank()) { "ActiveActivity.currentStepId must not be blank" }
        require(progress >= 0) { "ActiveActivity.progress must be >= 0" }
    }

    /** Сколько раз игрок входил в шаг [stepId]. 0 = ни разу. */
    fun visitCount(stepId: String): Int = visitedCounts[stepId] ?: 0

    /**
     * Отметить вход в шаг [stepId].
     *
     * Идемпотентности здесь нет намеренно: каждый вход — это новый вход.
     * Защита от двойного счёта живёт у вызывающего (движок считает только
     * реальную смену `currentStepId`).
     */
    fun withVisit(stepId: String): ActiveActivity =
        copy(visitedCounts = visitedCounts + (stepId to (visitCount(stepId) + 1)))

    /** Строковый стат [key]. `null` — не задан. */
    fun stringStat(key: String): String? = stringStats[key]

    /** Записать строковый стат. Пустое значение удаляет ключ. */
    fun withStringStat(key: String, value: String): ActiveActivity =
        if (value.isEmpty()) copy(stringStats = stringStats - key)
        else copy(stringStats = stringStats + (key to value))
}
