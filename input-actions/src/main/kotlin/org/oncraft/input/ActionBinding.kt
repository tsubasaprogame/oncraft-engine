package org.oncraft.input

/**
 * Role slot of a binding, used by settings UIs to group and label bindings.
 *
 * Slots are presentation metadata: they do not change how [ActionBinding] contributes to an action
 * and are not part of the duplicate-binding tuple. Two bindings of one action may use different
 * slots (for example a keyboard `PRIMARY` binding and a gamepad `GAMEPAD` binding for the same
 * action).
 */
enum class BindingSlot {
    /** Main binding of the action; usually the keyboard or mouse binding. */
    PRIMARY,

    /** Alternative binding of the action, for example a second key for the same action. */
    SECONDARY,

    /** Gamepad binding of the action. */
    GAMEPAD,
}

/**
 * Visibility and reassignability of a binding.
 *
 * [FIXED] bindings ignore profile overrides: [InputProfile.applyTo] keeps them, conflict
 * resolution never drops them, and [InputMap.rebind]/[InputMap.removeBinding] reject them.
 * [HIDDEN] bindings are fully functional at runtime and overridable like [ASSIGNABLE]; the flag
 * only tells settings UIs not to list them.
 */
enum class BindingKind {
    /** The user may rebind or override this binding. */
    ASSIGNABLE,

    /** The binding always keeps its default control and cannot be reassigned or removed. */
    FIXED,

    /** The binding is active at runtime but must not be shown in settings UIs. */
    HIDDEN,
}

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
 *
 * [slot] and [kind] are binding metadata: [slot] labels the binding's role for settings UIs and
 * [kind] controls reassignability/visibility (see [BindingKind]). Neither affects resolution;
 * resolution ignores them entirely.
 *
 * [ramp] is an optional per-tick attack rate for button controls. With `ramp = 0.25f` the
 * contribution reaches full scale after four held ticks (`heldTicks * ramp`, clamped to `1`). It is
 * ignored for axes, which already carry an analog value. A missing ramp keeps the historical
 * instant contribution, so existing maps resolve byte-identically.
 */
data class ActionBinding(
    val control: InputControl,
    val scale: Float = 1f,
    val deadZone: Float = 0f,
    val invert: Boolean = false,
    val slot: BindingSlot = BindingSlot.PRIMARY,
    val kind: BindingKind = BindingKind.ASSIGNABLE,
    val ramp: Float? = null,
) {
    init {
        validateBindingScale(scale)
        validateDeadZone(deadZone)
        if (ramp != null && (!ramp.isFinite() || ramp <= 0f)) {
            inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Binding ramp must be finite and positive, got $ramp",
            )
        }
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

/**
 * A direct binding together with the action and context that own it.
 *
 * Returned by [InputMap.bindingsFor]; the canonical order is context priority, context id,
 * action id and then the binding control.
 */
data class ScopedActionBinding(
    val contextId: String,
    val action: ActionId,
    val binding: ActionBinding,
)

/** A [ChordBinding] registered in a named context. */
data class ScopedChordBinding(
    val contextId: String,
    val binding: ChordBinding,
)

internal fun validateBindingScale(scale: Float) {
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
