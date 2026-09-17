package org.oncraft.engine.action

import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.QuestAction
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.withParameter

class SetParameterAction(
    override val id: String,
    private val parameterId: String,
    private val valueExpr: String,
    private val formulaFacade: (String, FormulaContext) -> Value
) : QuestAction {
    override suspend fun execute(state: QuestState): QuestState {
        val ctx = StateFormulaContext(state)
        val value = formulaFacade(valueExpr, ctx)
        return state.withParameter(parameterId, value.toAny())
    }
}
