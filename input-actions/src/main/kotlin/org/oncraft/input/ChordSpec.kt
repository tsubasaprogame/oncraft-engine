package org.oncraft.input

/**
 * An N-ary combination of button controls that must be held together.
 *
 * [ChordSpec] is the general form of the two-button [Chord]: the action fires while **every**
 * control in [controls] is held simultaneously. A [Chord] is the special case of two distinct
 * controls without a [primary]. Axis controls are rejected — combining analog axes into a chord is
 * ambiguous and belongs in game-specific logic.
 *
 * [primary] marks the control that acts as the trigger of the combination ("modifier + primary",
 * for example `Shift+Ctrl+Space`). When set it must be one of [controls]:
 *
 * - the combination is still active while all controls are held, so `isDown` does not change;
 * - the action's press edge follows the primary instead of the completion tick: `wasPressed` is
 *   true only on the tick when [primary] is newly pressed while every other control is held. If the
 *   primary is pressed before the other controls are held, the combination becomes active when the
 *   last control completes it but no fresh press edge is emitted;
 * - when [primary] is `null`, all controls are equal and the edge follows the action's own
 *   down/up trajectory, exactly like the legacy [Chord].
 *
 * While an active chord spec suppresses the individual bindings of **all** its controls inside the
 * same context for that tick, just as an active [Chord] suppresses its two controls.
 *
 * Use [of] for a canonical spec whose control order does not depend on the caller's argument
 * order; the direct constructor preserves the given order.
 */
data class ChordSpec(
    val controls: List<InputControl>,
    val primary: InputControl? = null,
) {
    init {
        if (controls.size < 2) {
            inputFailure(
                InputErrorCode.INVALID_CHORD,
                "A chord spec needs at least two different button controls",
            )
        }
        if (controls.any { !it.isButton }) {
            inputFailure(
                InputErrorCode.INVALID_CHORD,
                "A chord spec may only contain button controls",
            )
        }
        if (controls.map { it.stableId }.distinct().size != controls.size) {
            inputFailure(
                InputErrorCode.INVALID_CHORD,
                "A chord spec needs distinct controls, got ${controls.joinToString("+")}",
            )
        }
        if (primary != null && primary !in controls) {
            inputFailure(
                InputErrorCode.INVALID_CHORD,
                "Primary control '$primary' is not part of the chord spec ${controls.joinToString("+")}",
            )
        }
    }

    companion object {
        /** Returns a spec with controls ordered by [InputControl.stableId]. */
        fun of(vararg controls: InputControl, primary: InputControl? = null): ChordSpec =
            ChordSpec(controls.sortedBy { it.stableId }, primary)
    }
}

/**
 * Binds a [ChordSpec] to an action.
 *
 * Semantics mirror [ChordBinding] for the N-ary case: while the spec is active it contributes
 * `-scale` or `scale` to the action (digital sources, no dead zone) and suppresses the individual
 * bindings of all spec controls in the same context. A [primary] additionally steers the action's
 * press edge; see [ChordSpec.primary].
 */
data class ChordSpecBinding(
    val chordSpec: ChordSpec,
    val scale: Float = 1f,
    val invert: Boolean = false,
) {
    init {
        validateBindingScale(scale)
    }
}

/** A [ChordSpecBinding] registered in a named context. */
data class ScopedChordSpecBinding(
    val contextId: String,
    val binding: ChordSpecBinding,
)