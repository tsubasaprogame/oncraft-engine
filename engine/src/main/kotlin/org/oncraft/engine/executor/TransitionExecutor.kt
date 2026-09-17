package org.oncraft.engine.executor

import org.oncraft.engine.action.EngineException
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.toCompleted
import org.oncraft.quest.model.toFailed
import org.oncraft.quest.model.withLocation
import org.oncraft.quest.model.withVisit
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.Location
import org.oncraft.quest.model.Transition

class TransitionExecutor(
    private val registry: QuestActionRegistry,
    private val conditionChecker: ConditionChecker,
    private val formulaFacade: (String, FormulaContext) -> Value
) {
    suspend fun execute(
        state: QuestState,
        quest: Quest,
        transition: Transition,
        targetLocation: Location
    ): QuestState {
        // 1. Проверка условий
        val ctx = StateFormulaContext(state)
        if (!conditionChecker.checkAll(transition.conditions, ctx)) {
            throw EngineException("Conditions not met for transition ${transition.id}")
        }

        // 2. Применяем действия перехода
        var newState = transition.actions.fold(state) { acc, actionId ->
            registry.execute(actionId, acc)
        }

        // 3. onEnterActions целевой локации
        newState = targetLocation.onEnterActions.fold(newState) { acc, actionId ->
            registry.execute(actionId, acc)
        }

        // 4. Смена локации и отметка визита
        newState = newState
            .withLocation(targetLocation.id)
            .withVisit(targetLocation.id)

        // 5. Терминальные состояния
        newState = when {
            targetLocation.fail -> newState.toFailed("Reached fail location: ${targetLocation.id}")
            targetLocation.terminal -> newState.toCompleted()
            else -> newState
        }

        return newState
    }
}
