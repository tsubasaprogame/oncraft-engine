package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.event.model.GameEvent

/**
 * TD-21: движок Activities.
 *
 * Stateless — принимает ActivityState, возвращает обновлённый.
 * НЕ подписывается на EventBus. Вызывающий (Slices) подписывается
 * и вызывает progress() на каждое событие.
 *
 * MVP (шаг 3b-6):
 *  - start/abandon/progress для TALK_TO, KILL, VISIT, WAIT.
 *  - Без actions/rewards — шаг 3c.
 *  - Без ветвлений (choices) — шаг 3d.
 */
class ActivityEngine(
    private val registry: ActivityRegistry,
) {

    /**
     * Начать Activity у игрока.
     * Возвращает ActivityState с добавленной ActiveActivity.
     * Если Activity не найдена или уже активна/завершена — state
     * возвращается без изменений.
     */
    fun start(
        activityId: String,
        currentState: ActivityState,
        currentTick: Long,
    ): ActivityState {
        if (currentState.isActive(activityId)) return currentState
        val activity = registry.get(activityId) ?: return currentState
        if (!activity.repeatable && currentState.isCompleted(activityId)) {
            return currentState
        }
        val active = ActiveActivity(
            activityId = activity.id,
            currentStepId = activity.firstStep.id,
            progress = 0,
            startedAtTick = currentTick,
            registryVersion = activity.version,
        )
        return currentState.withActive(active)
    }

    /**
     * Отменить Activity. Удаляет из active.
     */
    fun abandon(
        activityId: String,
        currentState: ActivityState,
    ): ActivityState = currentState.withoutActive(activityId)

    /**
     * Обработать событие. Продвинуть все активные Activity, чьи
     * текущие шаги матчатся на событие.
     */
    fun progress(
        event: GameEvent,
        currentState: ActivityState,
        currentTick: Long,
    ): ProgressResult {
        var state = currentState
        var advanced = false

        // Пройти по всем активным Activity. Снимок map — на случай
        // мутации внутри.
        val activeSnapshot = state.active.toMap()
        for ((activityId, active) in activeSnapshot) {
            val activity = registry.get(activityId) ?: continue
            val step = activity.stepById(active.currentStepId) ?: continue
            val matched = matchCondition(step.condition, event)
            if (!matched) continue

            // Прогресс: для KILL — инкремент, для остальных — сразу.
            val newProgress = if (step.condition.type == ConditionType.KILL) {
                active.progress + 1
            } else {
                active.progress + 1
            }

            // Достигнут ли count (для KILL)?
            val requiredCount = if (step.condition.type == ConditionType.KILL) {
                step.condition.count.coerceAtLeast(1)
            } else {
                1
            }

            if (newProgress >= requiredCount) {
                // Шаг завершён.
                val nextStepId = step.nextStepId
                state = if (nextStepId == null) {
                    // Терминальный шаг — Activity завершена.
                    // MVP: без rewards. Шаг 3c.
                    state.withCompleted(activityId)
                } else {
                    // Переход к следующему шагу.
                    state.withActive(active.copy(
                        currentStepId = nextStepId,
                        progress = 0,
                    ))
                }
            } else {
                // Прогресс без завершения (KILL 2/3).
                state = state.withActive(active.copy(progress = newProgress))
            }
            advanced = true
        }

        return ProgressResult(
            newState = state,
            publishedEvents = emptyList(), // события публикует Slices
            advanced = advanced,
        )
    }

    /**
     * Матчит ли condition на событие.
     * MVP: TALK_TO, KILL, VISIT, WAIT.
     * CHOICE, DELIVER — следующие шаги.
     */
    private fun matchCondition(condition: Condition, event: GameEvent): Boolean {
        return when (condition.type) {
            ConditionType.TALK_TO -> matchTalkTo(condition, event)
            ConditionType.KILL -> matchKill(condition, event)
            ConditionType.VISIT -> matchVisit(condition, event)
            ConditionType.WAIT -> matchWait(condition, event)
            ConditionType.DELIVER -> false // TODO шаг 3d
            ConditionType.CHOICE -> false  // CHOICE не через события
        }
    }

    private fun matchTalkTo(condition: Condition, event: GameEvent): Boolean {
        if (event !is org.oncraft.event.model.DialogueCompletedEvent) return false
        val npcMatch = condition.npcId == null || condition.npcId == event.npcId
        val dialogueMatch = condition.dialogueId == null ||
            condition.dialogueId == event.dialogueId
        return npcMatch && dialogueMatch
    }

    private fun matchKill(condition: Condition, event: GameEvent): Boolean {
        if (event !is org.oncraft.event.model.ShipKilledEvent) return false
        val factionMatch = condition.factionId == null ||
            condition.factionId == event.targetFaction
        return factionMatch
    }

    private fun matchVisit(condition: Condition, event: GameEvent): Boolean {
        // Facility
        if (event is org.oncraft.event.model.FacilityEnteredEvent) {
            if (condition.facilityId != null && condition.facilityId == event.facilityId) {
                return true
            }
            if (condition.planetId != null && condition.planetId == event.planetId) {
                return true
            }
        }
        // Planet landing
        if (event is org.oncraft.event.model.LandingCompletedEvent) {
            if (condition.planetId != null && condition.planetId == event.planetId) {
                return true
            }
        }
        // System jump
        if (event is org.oncraft.event.model.SystemJumpedEvent) {
            if (condition.systemId != null && condition.systemId == event.toSystemId) {
                return true
            }
        }
        return false
    }

    private fun matchWait(condition: Condition, event: GameEvent): Boolean {
        // WAIT: срабатывает на TimeHourPassed каждый tick.
        // Здесь MVP: condition.ticks пока не используется.
        // Просто завершается при первом TimeHourPassed.
        // Правильно: сравнить (currentTick - startedAtTick) >= ticks.
        // Но engine stateless — не знает startedAtTick здесь.
        // См. Progress для WAIT в шаге 3d.
        return event is org.oncraft.event.model.TimeHourPassedEvent
    }
}
