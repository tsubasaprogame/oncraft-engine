package org.oncraft.input

/** Stable per-context snapshot used by [InputDiagnostics]. */
data class InputContextDiagnostic(
    val id: String,
    val priority: Int,
    val enabled: Boolean,
    val enabledByDefault: Boolean,
)

/** Stable per-action snapshot used by [InputDiagnostics]. */
data class InputActionDiagnostic(
    val action: ActionId,
    val isDown: Boolean,
    val wasPressed: Boolean,
    val wasReleased: Boolean,
    val value: Float,
    val pressedTicks: Int,
    val releasedTicks: Int,
    val bufferedTicks: Int,
)

/** Stable per-control snapshot used by [InputDiagnostics]. */
data class InputControlDiagnostic(
    val control: InputControl,
    val isDown: Boolean,
    val wasPressed: Boolean,
    val wasReleased: Boolean,
    val value: Float,
)

/**
 * Deterministic snapshot of the resolver: active context stack, registered actions and registered
 * controls, all in stable order.
 *
 * Ordering is contexts by descending priority then id, actions by [ActionId], controls by
 * [InputControl.stableId]. [toText] is intended for logs and golden tests; its layout is stable but
 * should not be parsed as a machine format.
 */
data class InputDiagnostics(
    val tick: Long,
    val activeContext: String?,
    val contexts: List<InputContextDiagnostic>,
    val actions: List<InputActionDiagnostic>,
    val controls: List<InputControlDiagnostic>,
) {
    fun toText(): String = buildString {
        append("tick=").append(tick).append('\n')
        append("activeContext=").append(activeContext ?: "none").append('\n')
        append("contexts:").append('\n')
        for (context in contexts) {
            append("  ").append(context.id)
                .append(" priority=").append(context.priority)
                .append(" enabled=").append(context.enabled)
                .append(" default=").append(context.enabledByDefault)
                .append('\n')
        }
        append("actions:").append('\n')
        for (action in actions) {
            append("  ").append(action.action.name)
                .append(" down=").append(action.isDown)
                .append(" pressed=").append(action.wasPressed)
                .append(" released=").append(action.wasReleased)
                .append(" value=").append(floatText(action.value))
                .append(" pressedTicks=").append(action.pressedTicks)
                .append(" releasedTicks=").append(action.releasedTicks)
                .append(" buffer=").append(action.bufferedTicks)
                .append('\n')
        }
        append("controls:").append('\n')
        for (control in controls) {
            append("  ").append(control.control.stableId)
                .append(" down=").append(control.isDown)
                .append(" pressed=").append(control.wasPressed)
                .append(" released=").append(control.wasReleased)
                .append(" value=").append(floatText(control.value))
                .append('\n')
        }
    }.trimEnd('\n')
}

private fun floatText(value: Float): String = if (value == 0f) "0" else value.toString()
