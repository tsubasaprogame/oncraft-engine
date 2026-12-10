package org.oncraft.input

/**
 * One control sample inside an [InputFrame].
 *
 * Frames describe the *current physical state*, not queued events:
 *
 * - [Button] carries whether the button is held. Press/release edges are derived by
 *   [InputActions.update] from the previous tick, so an adapter that drops or coalesces an event
 *   cannot leave a key logically stuck.
 * - [Axis] carries a finite raw value. [InputFrame] clamps it into `-1..1`; non-finite values are
 *   rejected.
 *
 * A control may not appear twice in the same frame.
 */
sealed class InputSignal {
    abstract val control: InputControl

    data class Button(
        override val control: InputControl,
        val isDown: Boolean,
    ) : InputSignal() {
        init {
            if (!control.isButton) {
                inputFailure(
                    InputErrorCode.INVALID_SIGNAL,
                    "Control '$control' is not a button",
                )
            }
        }
    }

    data class Axis(
        override val control: InputControl,
        val value: Float,
    ) : InputSignal() {
        init {
            if (!control.isAxis) {
                inputFailure(
                    InputErrorCode.INVALID_SIGNAL,
                    "Control '$control' is not an axis",
                )
            }
            if (!value.isFinite()) {
                inputFailure(
                    InputErrorCode.INVALID_SIGNAL,
                    "Axis value for '$control' must be finite, got $value",
                )
            }
        }
    }

    companion object {
        fun button(control: InputControl, isDown: Boolean = true): Button = Button(control, isDown)

        fun axis(control: InputControl, value: Float): Axis = Axis(control, value)
    }
}
