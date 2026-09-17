package org.oncraft.engine.executor

import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.Condition

class ConditionChecker(
    private val formulaFacade: (String, FormulaContext) -> Value
) {
    fun checkAll(conditions: List<Condition>, context: FormulaContext): Boolean =
        conditions.all { cond ->
            val result = formulaFacade(cond.expression, context)
            result.isTruthy
        }
}
