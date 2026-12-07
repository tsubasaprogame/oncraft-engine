package org.oncraft.app.slices.session

import org.oncraft.system.state.SystemState

/**
 * TD-6c / TD-20.7: фабрика SystemRuntime.
 *
 * MVP: ROUND_TRIP_NOOP — expand/compress без реальной трансформации.
 * См. правило 21 (ROUND_TRIP_NOOP).
 */
interface SystemRuntimeFactory {
    fun expand(systemId: String, seed: Long, tick: Long): SystemRuntime
    fun compress(runtime: SystemRuntime): SystemState

    companion object {
        val ROUND_TRIP_NOOP: SystemRuntimeFactory = object : SystemRuntimeFactory {
            override fun expand(systemId: String, seed: Long, tick: Long): SystemRuntime =
                SystemRuntime(systemId, SystemState(systemId = systemId, tick = tick))

            override fun compress(runtime: SystemRuntime): SystemState = runtime.state
        }
    }
}

/**
 * SystemRuntime — минимальная обёртка. MVP.
 * Позже — расширить кораблями, боевыми сессиями, AI.
 */
data class SystemRuntime(
    val systemId: String,
    val state: SystemState,
)
