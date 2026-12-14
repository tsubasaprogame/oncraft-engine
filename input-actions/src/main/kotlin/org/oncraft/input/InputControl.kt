package org.oncraft.input

/**
 * Platform-neutral physical control.
 *
 * Names are canonical engine-level identifiers, not native key codes: `Key("W")`,
 * `Key("Space")`, `Key("Escape")`, `MouseButton("Left")`, `GamepadButton("South")`,
 * `GamepadAxis("LeftTrigger")` and `GamepadStick("Left", StickAxis.X)`. Adapters are responsible
 * for translating winit/LWJGL/Compose values into these names.
 *
 * Names must be non-blank, must not carry surrounding whitespace and must not contain ISO control
 * characters. No case folding or alias resolution happens here: `Key("W")` and `Key("w")` are
 * different controls. The docs recommend ASCII PascalCase names so that adapter tables stay
 * portable.
 *
 * Controls are [Comparable] by [stableId], which gives frames, maps and diagnostics a deterministic
 * order independent of hash iteration.
 */
sealed class InputControl : Comparable<InputControl> {
    /** Stable, state-independent identifier such as `key:W` or `stick:Left:x`. */
    abstract val stableId: String

    /** True for key, mouse and gamepad button controls; false for axis controls. */
    open val isButton: Boolean get() = false

    /** True for gamepad axes and stick axes; false for button controls. */
    open val isAxis: Boolean get() = false

    final override fun compareTo(other: InputControl): Int = stableId.compareTo(other.stableId)

    /** Physical keyboard key. The code is a canonical engine name, for example `"W"` or `"Escape"`. */
    data class Key(val code: String) : InputControl() {
        init {
            validateControlToken(code, "key code")
        }

        override val stableId: String get() = "key:$code"
        override val isButton: Boolean get() = true
    }

    /**
     * Layout-independent physical key, named by its W3C `KeyboardEvent.code` value.
     *
     * Examples: `PhysicalKey("KeyW")`, `PhysicalKey("Space")`, `PhysicalKey("ArrowUp")`. Unlike
     * [Key], this identifies a key by position, so an AZERTY user pressing the key at the QWERTY
     * `W` position still matches `PhysicalKey("KeyW")`. Adapters that can report both layers should
     * emit the physical control in addition to the logical [Key]; a physical binding wins over a
     * logical `Key` binding for the same action in the same context (see `docs/INPUT-ACTIONS.md`).
     */
    data class PhysicalKey(val code: String) : InputControl() {
        init {
            validateControlToken(code, "physical key code")
        }

        override val stableId: String get() = "physical:$code"
        override val isButton: Boolean get() = true
    }

    /** Mouse button, for example `"Left"`, `"Right"` or `"Middle"`. */
    data class MouseButton(val name: String) : InputControl() {
        init {
            validateControlToken(name, "mouse button name")
        }

        override val stableId: String get() = "mouse:$name"
        override val isButton: Boolean get() = true
    }

    /** Gamepad digital button, for example `"South"`, `"North"`, `"Start"` or `"LeftBumper"`. */
    data class GamepadButton(val name: String) : InputControl() {
        init {
            validateControlToken(name, "gamepad button name")
        }

        override val stableId: String get() = "pad:$name"
        override val isButton: Boolean get() = true
    }

    /** Gamepad analog trigger or single-axis control, for example `"LeftTrigger"`. */
    data class GamepadAxis(val name: String) : InputControl() {
        init {
            validateControlToken(name, "gamepad axis name")
        }

        override val stableId: String get() = "axis:$name"
        override val isAxis: Boolean get() = true
    }

    /** One axis of a named gamepad stick, for example `GamepadStick("Left", StickAxis.X)`. */
    data class GamepadStick(val name: String, val axis: StickAxis) : InputControl() {
        init {
            validateControlToken(name, "gamepad stick name")
        }

        override val stableId: String get() = "stick:$name:${axis.name.lowercase()}"
        override val isAxis: Boolean get() = true
    }
}

/** Horizontal or vertical axis of a gamepad stick. */
enum class StickAxis {
    X,
    Y,
}

private fun validateControlToken(value: String, label: String) {
    require(value.isNotBlank()) { "$label must not be blank" }
    require(value == value.trim()) {
        "$label must not have surrounding whitespace: '$value'"
    }
    require(value.none { it.isISOControl() }) {
        "$label must not contain control characters: '$value'"
    }
}
