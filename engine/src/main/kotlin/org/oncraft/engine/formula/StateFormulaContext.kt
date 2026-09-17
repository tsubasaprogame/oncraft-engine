package org.oncraft.engine.formula

import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.QuestState

class StateFormulaContext(private val state: QuestState) : FormulaContext {
    override fun getParameter(name: String): Value? =
        state.parameters[name]?.let { toValue(it) }

    override fun hasParameter(name: String): Boolean =
        state.parameters.containsKey(name)

    override fun setParameter(name: String, value: Value) {
        throw UnsupportedOperationException("State is immutable")
    }

    private fun toValue(any: Any): Value = when (any) {
        is Number -> Value.Number(any.toDouble())
        is String -> Value.Str(any)
        is Boolean -> Value.Bool(any)
        else -> Value.Null
    }
}
