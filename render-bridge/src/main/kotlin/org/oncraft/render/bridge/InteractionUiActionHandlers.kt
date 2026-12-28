package org.oncraft.render.bridge

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind

/**
 * Real UI-action handlers backed by interaction dispatch.
 *
 * Used by [BridgeMain] and covered by tests without constructing a full bridge.
 */
fun interactionUiActionHandlers(
    dispatch: suspend (RenderCommand, Long) -> Result<*>,
): Map<String, suspend (RenderCommand, Long) -> Result<*>> = mapOf(
    "start-hub-dialogue" to { command, tick ->
        dispatch(command.copy(kind = RenderCommandKind.START_HUB_DIALOGUE), tick)
    },
    "close-dialogue" to { command, tick ->
        val sessionId = command.uiActionPayload?.takeIf { it.isNotBlank() }
        if (sessionId == null) {
            Result.Failure(OnCraftError.ValidationError("close-dialogue requires sessionId payload"))
        } else {
            dispatch(command.copy(kind = RenderCommandKind.CLOSE_DIALOGUE, sessionId = sessionId), tick)
        }
    },
    "choose-dialogue" to { command, tick ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val sessionId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val choiceId = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        if (sessionId == null || choiceId == null) {
            Result.Failure(OnCraftError.ValidationError("choose-dialogue requires 'sessionId|choiceId' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.CHOOSE_DIALOGUE, sessionId = sessionId, choiceId = choiceId),
                tick,
            )
        }
    },
    "refuel" to { command, tick ->
        dispatch(command.copy(kind = RenderCommandKind.REFUEL), tick)
    },
    "accept-activity" to { command, tick ->
        val activityId = command.uiActionPayload?.takeIf { it.isNotBlank() }
        if (activityId == null) {
            Result.Failure(OnCraftError.ValidationError("accept-activity requires activityId payload"))
        } else {
            dispatch(command.copy(kind = RenderCommandKind.ACCEPT_ACTIVITY, targetId = activityId), tick)
        }
    },
    "turn-in-activity" to { command, tick ->
        val activityId = command.uiActionPayload?.takeIf { it.isNotBlank() }
        if (activityId == null) {
            Result.Failure(OnCraftError.ValidationError("turn-in-activity requires activityId payload"))
        } else {
            dispatch(command.copy(kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = activityId), tick)
        }
    },
    "choose-activity" to { command, tick ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val activityId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val choiceId = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        if (activityId == null || choiceId == null) {
            Result.Failure(OnCraftError.ValidationError("choose-activity requires 'activityId|choiceId' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.CHOOSE_ACTIVITY, targetId = activityId, choiceId = choiceId),
                tick,
            )
        }
    },
    "buy-market-item" to { command, tick ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val templateId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val quantity = parts.getOrNull(1)?.toIntOrNull()
        if (templateId == null || quantity == null || quantity <= 0) {
            Result.Failure(OnCraftError.ValidationError("buy-market-item requires 'templateId|quantity>0' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.BUY_MARKET_ITEM, targetId = templateId, quantity = quantity),
                tick,
            )
        }
    },
    "sell-market-item" to { command, tick ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val instanceId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val quantity = parts.getOrNull(1)?.toIntOrNull()
        if (instanceId == null || quantity == null || quantity <= 0) {
            Result.Failure(OnCraftError.ValidationError("sell-market-item requires 'instanceId|quantity>0' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.SELL_MARKET_ITEM, targetId = instanceId, quantity = quantity),
                tick,
            )
        }
    },
)
