package org.oncraft.input

/**
 * Resolved state of one action for the tick that was just processed.
 *
 * [value] is the deterministic combination of all visible bindings (see `docs/INPUT-ACTIONS.md`):
 * the contribution with the largest absolute value wins, ties keep the first contribution in map
 * order, buttons contribute `±scale`, and the result is clamped to `-1..1`.
 *
 * [pressedTicks] counts consecutive ticks the action has been down (0 while up).
 * [releasedTicks] counts consecutive ticks the action has been up (0 while down; it starts at 1 on
 * the first tick after initialization). `wasPressed`/`wasReleased` are single-tick edges derived from
 * the previous tick.
 */
data class ActionState(
    val action: ActionId,
    val isDown: Boolean = false,
    val wasPressed: Boolean = false,
    val wasReleased: Boolean = false,
    val value: Float = 0f,
    val pressedTicks: Int = 0,
    val releasedTicks: Int = 0,
) {
    companion object {
        fun neutral(action: ActionId): ActionState = ActionState(action = action)
    }
}

/**
 * Resolved state of one physical control for the tick that was just processed.
 *
 * Buttons use `1`/`0` values and press/release edges. Axes expose their clamped raw value;
 * `isDown` means the value is non-zero, and edges are zero-crossings. Controls that disappear from a
 * frame report a release on that tick and neutral state afterwards.
 */
data class ControlState(
    val control: InputControl,
    val isDown: Boolean = false,
    val wasPressed: Boolean = false,
    val wasReleased: Boolean = false,
    val value: Float = 0f,
    /** Consecutive ticks the control has been down; 0 while released. */
    val heldTicks: Int = 0,
)
