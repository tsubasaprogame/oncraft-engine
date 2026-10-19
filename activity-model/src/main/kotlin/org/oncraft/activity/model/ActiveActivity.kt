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
) {
    init {
        require(activityId.isNotBlank()) { "ActiveActivity.activityId must not be blank" }
        require(currentStepId.isNotBlank()) { "ActiveActivity.currentStepId must not be blank" }
        require(progress >= 0) { "ActiveActivity.progress must be >= 0" }
    }
}
