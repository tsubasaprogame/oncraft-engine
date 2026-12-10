package org.oncraft.input

import java.util.TreeMap

/**
 * Immutable snapshot of the physical controls held during one engine tick.
 *
 * An adapter builds a complete snapshot every tick: buttons that are currently held and axes with
 * their current values. A control that is absent from the frame is treated as released (`0`), which
 * clears stale signals automatically. Duplicate signals are rejected so adapter bugs surface early.
 *
 * Axes are finite and clamped into `-1..1` when the frame is built. Signals and iteration are
 * ordered by [InputControl.stableId], so the same logical input always produces the same frame
 * order.
 *
 * Transitions are not part of the frame. [InputActions.update] derives `wasPressed`/`wasReleased`
 * from the previous tick, which makes a snapshot robust against dropped platform events.
 */
class InputFrame private constructor(
    private val buttons: Map<InputControl, Boolean>,
    private val axes: Map<InputControl, Float>,
) {
    /** Controls that are currently held as buttons, in stable order. */
    val buttonsDown: Set<InputControl> get() = immutableSet(buttons.filterValues { it }.keys)

    /** Button controls present in this frame, in stable order. */
    fun buttonControls(): Set<InputControl> = immutableSet(buttons.keys)

    /** Axis controls present in this frame, in stable order. */
    fun axisControls(): Set<InputControl> = immutableSet(axes.keys)

    /** True when [control] appears in this frame, regardless of its value. */
    fun contains(control: InputControl): Boolean =
        buttons.containsKey(control) || axes.containsKey(control)

    /** True when [control] is held as a button; false for axes, released buttons and missing controls. */
    fun isDown(control: InputControl): Boolean = buttons[control] == true

    /** Clamped axis value; `0` for missing controls and for button controls. */
    fun axisValue(control: InputControl): Float = axes[control] ?: 0f

    /** All signals in stable order: buttons first, then axes, each sorted by control. */
    fun signals(): List<InputSignal> {
        val result = ArrayList<InputSignal>(buttons.size + axes.size)
        for ((control, down) in buttons) {
            result += InputSignal.Button(control, down)
        }
        for ((control, value) in axes) {
            result += InputSignal.Axis(control, value)
        }
        return immutableList(result)
    }

    class Builder internal constructor() {
        private val buttons = TreeMap<InputControl, Boolean>()
        private val axes = TreeMap<InputControl, Float>()

        fun button(control: InputControl, isDown: Boolean = true): Builder {
            if (!control.isButton) {
                inputFailure(InputErrorCode.INVALID_SIGNAL, "Control '$control' is not a button")
            }
            if (buttons.put(control, isDown) != null) {
                inputFailure(
                    InputErrorCode.DUPLICATE_SIGNAL,
                    "Button '$control' is supplied more than once in one frame",
                )
            }
            return this
        }

        fun axis(control: InputControl, value: Float): Builder {
            if (!control.isAxis) {
                inputFailure(InputErrorCode.INVALID_SIGNAL, "Control '$control' is not an axis")
            }
            if (!value.isFinite()) {
                inputFailure(
                    InputErrorCode.INVALID_SIGNAL,
                    "Axis value for '$control' must be finite, got $value",
                )
            }
            if (axes.put(control, clampUnit(value)) != null) {
                inputFailure(
                    InputErrorCode.DUPLICATE_SIGNAL,
                    "Axis '$control' is supplied more than once in one frame",
                )
            }
            return this
        }

        fun signal(signal: InputSignal): Builder = when (signal) {
            is InputSignal.Button -> button(signal.control, signal.isDown)
            is InputSignal.Axis -> axis(signal.control, signal.value)
        }

        fun build(): InputFrame = InputFrame(
            buttons = immutableMap(buttons),
            axes = immutableMap(axes),
        )
    }

    companion object {
        private val EMPTY = Builder().build()

        fun empty(): InputFrame = EMPTY

        fun builder(): Builder = Builder()

        fun of(vararg signals: InputSignal): InputFrame {
            val builder = builder()
            for (signal in signals) {
                builder.signal(signal)
            }
            return builder.build()
        }
    }
}
