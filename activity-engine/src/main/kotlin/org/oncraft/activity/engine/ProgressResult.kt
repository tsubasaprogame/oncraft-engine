package org.oncraft.activity.engine

import org.oncraft.activity.model.ActivityState
import org.oncraft.event.model.GameEvent

/**
 * TD-21: результат одного шага progress.
 * - newState: обновлённое ActivityState (может совпадать с входным).
 * - publishedEvents: события, которые нужно опубликовать через EventBus
 *   (ActivityStarted, ActivityStepCompleted, ActivityCompleted).
 * - advanced: было ли продвижение (для логирования/UI).
 */
data class ProgressResult(
    val newState: ActivityState,
    val publishedEvents: List<GameEvent> = emptyList(),
    val advanced: Boolean = false,
) {
    companion object {
        fun noChange(state: ActivityState): ProgressResult =
            ProgressResult(newState = state)
    }
}
