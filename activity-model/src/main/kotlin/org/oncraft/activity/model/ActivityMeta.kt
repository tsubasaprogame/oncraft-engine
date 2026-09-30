package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonIgnore

/**
 * TD-21: UI-обёртка над Activity + опциональным ActiveActivity.
 * Для отображения в TasksScreen.
 *
 * Не сериализуется. Только runtime представление.
 */
data class ActivityMeta(
    val activity: Activity,
    val active: ActiveActivity?,
) {
    val id: String get() = activity.id
    val title: String get() = activity.title
    val kind: ActivityKind get() = activity.kind
    val source: ActivitySource get() = activity.source

    @get:JsonIgnore
    val isActive: Boolean get() = active != null

    @get:JsonIgnore
    val totalSteps: Int get() = activity.steps.size

    /**
     * Сколько шагов завершено. MVP: считаем через индекс текущего шага
     * в списке steps.
     */
    @get:JsonIgnore
    val completedSteps: Int
        get() {
            val a = active ?: return 0
            // TD-21.6-d: на терминальном шаге с returnToGiver=true
            // currentStepId не двигается, но все шаги уже выполнены.
            if (a.readyToTurnIn) return totalSteps
            val idx = activity.steps.indexOfFirst { it.id == a.currentStepId }
            return if (idx < 0) 0 else idx
        }

    @get:JsonIgnore
    val currentStep: Step?
        get() {
            val a = active ?: return null
            return activity.stepById(a.currentStepId)
        }
}
