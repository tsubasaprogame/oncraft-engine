package org.oncraft.input

/**
 * Binds one physical control to one action.
 *
 * Resolution for an axis control:
 *
 * ```text
 * raw   = frame value clamped to -1..1
 * dead  = applyDeadZone(raw, deadZone)   // 0 inside the zone, rescaled outside
 * value = clamp((if (invert) -dead else dead) * scale, -1..1)
 * ```
 *
 * For a button control `deadZone` is ignored; the effective value is `-scale` or `scale` while the
 * button is held and `0` while it is released.
 *
 * [scale] must be finite and non-zero. [deadZone] must be finite and in `0.0 <= deadZone < 1.0`.
 * Inversion is applied after the dead zone and before scaling. The resulting contribution is
 * clamped to `-1..1`.
 */
data class ActionBinding(
    val control: InputControl,
    val scale: Float = 1f,
    val deadZone: Float = 0f,
    val invert: Boolean = false,
) {
    init {
        validateBindingScale(scale)
        validateDeadZone(deadZone)
    }
}

/**
 * Two buttons that must be held together to form one action source.
 *
 * Chords are button-only by design: combining two analog axes into a chord is ambiguous and belongs
 * in game-specific logic. Use [of] to build a canonical chord whose control order does not depend on
 * the caller's argument order.
 */
data class Chord(
    val first: InputControl,
    val second: InputControl,
) {
    init {
        if (first == second) {
            inputFailure(InputErrorCode.INVALID_CHORD, "A chord needs two different controls")
        }
        if (!first.isButton || !second.isButton) {
            inputFailure(InputErrorCode.INVALID_CHORD, "A chord may only contain button controls")
        }
    }

    companion object {
        /** Returns a chord with controls ordered by [InputControl.stableId]. */
        fun of(first: InputControl, second: InputControl): Chord =
            if (first.stableId <= second.stableId) Chord(first, second) else Chord(second, first)
    }
}

/**
 * Binds a [Chord] to an action.
 *
 * While the chord is active it also suppresses the individual bindings of both chord controls in
 * the same context for that tick, so `A+B` does not also fire `A` and `B`. The action value is
 * `-scale` or `scale`; there is no dead zone because both sources are digital.
 */
data class ChordBinding(
    val chord: Chord,
    val scale: Float = 1f,
    val invert: Boolean = false,
) {
    init {
        validateBindingScale(scale)
    }
}

/** An [ActionBinding] registered in a named context. */
data class ScopedBinding(
    val contextId: String,
    val binding: ActionBinding,
)

/** A [ChordBinding] registered in a named context. */
data class ScopedChordBinding(
    val contextId: String,
    val binding: ChordBinding,
)

private fun validateBindingScale(scale: Float) {
    if (!scale.isFinite() || scale == 0f) {
        inputFailure(
            InputErrorCode.INVALID_BINDING,
            "Binding scale must be finite and non-zero, got $scale",
        )
    }
}

private fun validateDeadZone(deadZone: Float) {
    if (!deadZone.isFinite() || deadZone < 0f || deadZone >= 1f) {
        inputFailure(
            InputErrorCode.INVALID_BINDING,
            "Dead zone must be finite and in 0.0 <= deadZone < 1.0, got $deadZone",
        )
    }
}
