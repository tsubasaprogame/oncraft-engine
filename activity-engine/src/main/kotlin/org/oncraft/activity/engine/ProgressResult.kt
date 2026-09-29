package org.oncraft.activity.engine

import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Reward
import org.oncraft.event.model.GameEvent

/**
 * TD-21: результат одного шага progress.
 *
 * ActivityEngine не выдаёт награды сам — возвращает списки,
 * которые Slices-слой применит через PlayerEngine.
 *
 * - newState: обновлённое ActivityState.
 * - publishedEvents: события для EventBus (ActivityStarted,
 *   ActivityStepCompleted, ActivityCompleted, ActivityAbandoned).
 * - pendingActions: onComplete из завершённых шагов, по порядку.
 * - pendingRewards: reward завершённых Activity (обычно 0-1 за вызов).
 * - advanced: было ли продвижение.
 */
data class ProgressResult(
    val newState: ActivityState,
    val publishedEvents: List<GameEvent> = emptyList(),
    val pendingActions: List<Action> = emptyList(),
    val pendingRewards: List<Reward> = emptyList(),
    val advanced: Boolean = false,
) {
    companion object {
        fun noChange(state: ActivityState): ProgressResult =
            ProgressResult(newState = state)
    }
}
