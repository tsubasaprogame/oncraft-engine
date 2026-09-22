package org.oncraft.tick.model

/**
 * Accumulator for fixed-step logic tick loop with variable game speed.
 *
 * Called once per real wall-clock interval (TickConfig.LOGIC_INTERVAL_MS).
 * Returns how many logic ticks to run and the residual accumulator.
 *
 * Pure function. No side effects. No coroutines. Testable.
 */
data class TickAccumulator(val residual: Double = 0.0) {

    init {
        require(residual >= 0.0) { "residual must be >= 0, got $residual" }
        require(residual < 1.0) { "residual must be < 1, got $residual" }
    }

    /**
     * Apply one real-tick step with the given game speed multiplier.
     *
     * Returns new accumulator state and number of logic ticks to run.
     *
     * Example (gameSpeed = 1.0): each step returns ticksToRun = 1.
     * Example (gameSpeed = 0.5): first step ticks=0, second step ticks=1.
     * Example (gameSpeed = 5.0): each step returns ticksToRun = 5.
     */
    fun step(gameSpeed: Double): StepResult {
        require(gameSpeed > 0.0) { "gameSpeed must be > 0, got $gameSpeed" }
        val sum = residual + gameSpeed
        val ticks = sum.toInt() // floor for positive
        val newResidual = sum - ticks
        return StepResult(TickAccumulator(newResidual), ticks)
    }
}

data class StepResult(
    val next: TickAccumulator,
    val ticksToRun: Int
)
