package org.oncraft.render.bridge

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.render.api.RenderCommand

/**
 * Dispatches UI-document actions by [RenderCommand.uiActionId].
 *
 * Unknown ids return a stable protocol error so hosts can wire an allowlist
 * without falling back to the "no boundary" unsupported-command path.
 */
class DispatchingUiActionBoundary(
    handlers: Map<String, suspend (RenderCommand, Long) -> Result<*>> = emptyMap(),
) : UiActionBoundary {
    private val handlers = handlers.toMap()

    override suspend fun dispatch(command: RenderCommand): Result<*> = dispatch(command, 0L)

    override suspend fun dispatch(command: RenderCommand, tick: Long): Result<*> {
        val actionId = command.uiActionId?.trim().orEmpty()
        val handler = handlers[actionId]
            ?: return Result.Failure(
                OnCraftError.ValidationError("Unknown UI action: $actionId"),
            )
        return handler(command, tick)
    }

    companion object {
        /** Built-in no-op actions safe to accept from any UI document. */
        fun withDefaults(
            extraHandlers: Map<String, suspend (RenderCommand, Long) -> Result<*>> = emptyMap(),
        ): DispatchingUiActionBoundary = DispatchingUiActionBoundary(
            linkedMapOf<String, suspend (RenderCommand, Long) -> Result<*>>(
                "ping" to { _, _ -> Result.Success(Unit) },
                "noop" to { _, _ -> Result.Success(Unit) },
                "dismiss" to { _, _ -> Result.Success(Unit) },
                "back" to { _, _ -> Result.Success(Unit) },
                "confirm" to { _, _ -> Result.Success(Unit) },
                "close" to { _, _ -> Result.Success(Unit) },
                "open" to { _, _ -> Result.Success(Unit) },
                "next" to { _, _ -> Result.Success(Unit) },
                "prev" to { _, _ -> Result.Success(Unit) },
                "refresh" to { _, _ -> Result.Success(Unit) },
                "select" to { _, _ -> Result.Success(Unit) },
                "cancel" to { _, _ -> Result.Success(Unit) },
                "toggle" to { _, _ -> Result.Success(Unit) },
                "submit" to { _, _ -> Result.Success(Unit) },
                "help" to { _, _ -> Result.Success(Unit) },
                "apply" to { _, _ -> Result.Success(Unit) },
            ).also { it.putAll(extraHandlers) },
        )
    }
}
