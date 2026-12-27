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
): Map<String, suspend (RenderCommand) -> Result<*>> = mapOf(
    "start-hub-dialogue" to { command ->
        dispatch(command.copy(kind = RenderCommandKind.START_HUB_DIALOGUE), 0L)
    },
    "close-dialogue" to { command ->
        val sessionId = command.uiActionPayload?.takeIf { it.isNotBlank() }
        if (sessionId == null) {
            Result.Failure(OnCraftError.ValidationError("close-dialogue requires sessionId payload"))
        } else {
            dispatch(command.copy(kind = RenderCommandKind.CLOSE_DIALOGUE, sessionId = sessionId), 0L)
        }
    },
    "choose-dialogue" to { command ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val sessionId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val choiceId = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        if (sessionId == null || choiceId == null) {
            Result.Failure(OnCraftError.ValidationError("choose-dialogue requires 'sessionId|choiceId' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.CHOOSE_DIALOGUE, sessionId = sessionId, choiceId = choiceId),
                0L,
            )
        }
    },
    "refuel" to { command ->
        dispatch(command.copy(kind = RenderCommandKind.REFUEL), 0L)
    },
    "accept-activity" to { command ->
        val activityId = command.uiActionPayload?.takeIf { it.isNotBlank() }
        if (activityId == null) {
            Result.Failure(OnCraftError.ValidationError("accept-activity requires activityId payload"))
        } else {
            dispatch(command.copy(kind = RenderCommandKind.ACCEPT_ACTIVITY, targetId = activityId), 0L)
        }
    },
    "turn-in-activity" to { command ->
        val activityId = command.uiActionPayload?.takeIf { it.isNotBlank() }
        if (activityId == null) {
            Result.Failure(OnCraftError.ValidationError("turn-in-activity requires activityId payload"))
        } else {
            dispatch(command.copy(kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = activityId), 0L)
        }
    },
    "choose-activity" to { command ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val activityId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val choiceId = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        if (activityId == null || choiceId == null) {
            Result.Failure(OnCraftError.ValidationError("choose-activity requires 'activityId|choiceId' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.CHOOSE_ACTIVITY, targetId = activityId, choiceId = choiceId),
                0L,
            )
        }
    },
    "buy-market-item" to { command ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val templateId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val quantity = parts.getOrNull(1)?.toIntOrNull()
        if (templateId == null || quantity == null) {
            Result.Failure(OnCraftError.ValidationError("buy-market-item requires 'templateId|quantity' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.BUY_MARKET_ITEM, targetId = templateId, quantity = quantity),
                0L,
            )
        }
    },
    "sell-market-item" to { command ->
        val payload = command.uiActionPayload.orEmpty()
        val parts = payload.split('|', limit = 2)
        val templateId = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val quantity = parts.getOrNull(1)?.toIntOrNull()
        if (templateId == null || quantity == null) {
            Result.Failure(OnCraftError.ValidationError("sell-market-item requires 'templateId|quantity' payload"))
        } else {
            dispatch(
                command.copy(kind = RenderCommandKind.SELL_MARKET_ITEM, targetId = templateId, quantity = quantity),
                0L,
            )
        }
    },
)
