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
    handlers: Map<String, suspend (RenderCommand) -> Result<*>> = emptyMap(),
) : UiActionBoundary {
    private val handlers = handlers.toMap()

    override suspend fun dispatch(command: RenderCommand): Result<*> {
        val actionId = command.uiActionId?.trim().orEmpty()
        val handler = handlers[actionId]
            ?: return Result.Failure(
                OnCraftError.ValidationError("Unknown UI action: $actionId"),
            )
        return handler(command)
    }

    companion object {
        /** Built-in no-op actions safe to accept from any UI document. */
        fun withDefaults(
            extraHandlers: Map<String, suspend (RenderCommand) -> Result<*>> = emptyMap(),
        ): DispatchingUiActionBoundary = DispatchingUiActionBoundary(
            linkedMapOf<String, suspend (RenderCommand) -> Result<*>>(
                "ping" to { Result.Success(Unit) },
                "noop" to { Result.Success(Unit) },
                "dismiss" to { Result.Success(Unit) },
                "back" to { Result.Success(Unit) },
                "confirm" to { Result.Success(Unit) },
                "close" to { Result.Success(Unit) },
                "open" to { Result.Success(Unit) },
                "next" to { Result.Success(Unit) },
                "prev" to { Result.Success(Unit) },
                "refresh" to { Result.Success(Unit) },
                "select" to { Result.Success(Unit) },
                "cancel" to { Result.Success(Unit) },
                "toggle" to { Result.Success(Unit) },
                "submit" to { Result.Success(Unit) },
                "help" to { Result.Success(Unit) },
                "apply" to { Result.Success(Unit) },
            ).also { it.putAll(extraHandlers) },
        )
    }
}
