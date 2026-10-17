package org.oncraft.stat.model

/**
 * Исход броска.
 *
 * CRIT    — критический успех (raw >= critMin)
 * SUCCESS — обычный успех
 * FAIL    — провал (raw <= failMax)
 *
 * Границы inclusive. failMax < critMin гарантируется StatConfig.validate().
 */
enum class RollOutcome {
    CRIT,
    SUCCESS,
    FAIL
}
