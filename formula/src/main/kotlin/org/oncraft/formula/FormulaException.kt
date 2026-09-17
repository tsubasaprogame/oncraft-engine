package org.oncraft.formula

import org.oncraft.core.errors.OnCraftError

/**
 * Exception thrown during formula parsing or evaluation.
 */
class FormulaException(
    message: String,
    cause: Throwable? = null
) : OnCraftError.FormulaError(message, cause)
