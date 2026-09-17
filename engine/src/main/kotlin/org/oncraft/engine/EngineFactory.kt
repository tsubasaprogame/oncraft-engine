package org.oncraft.engine

import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.engine.loader.QuestLoader

object EngineFactory {
    fun create(
        loader: QuestLoader,
        registry: QuestActionRegistry = QuestActionRegistry(),
        formulaFacade: (String, FormulaContext) -> Value = { _, _ ->
            Value.Bool(true)
        }
    ): QuestEngine = QuestEngine(loader, registry, formulaFacade)
}
