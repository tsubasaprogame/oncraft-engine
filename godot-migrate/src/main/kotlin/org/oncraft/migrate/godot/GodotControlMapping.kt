package org.oncraft.migrate.godot

/**
 * Godot 3.x / 4.x control mapping.
 *
 * Godot 4 stores special keys as `SPECIAL = 1 << 22` plus an offset; Godot 3
 * uses `SPECIAL = 1 << 24` with the same offsets for the keys this tool knows.
 * Both generations therefore share one offset table. ASCII letters, digits and
 * punctuation keep their code point in both versions.
 */
internal object GodotControlMapping {
    private const val GODOT4_SPECIAL = 4_194_304L // 1 shl 22
    private const val GODOT3_SPECIAL = 16_777_216L // 1 shl 24

    /** Canonical key name resolved from one `InputEventKey`. */
    data class ResolvedKey(val code: Long, val sourceField: String)

    /** Canonical gamepad axis target. */
    sealed interface AxisTarget {
        data class Stick(val name: String, val axis: String) : AxisTarget
        data class Trigger(val name: String) : AxisTarget
    }

    fun resolveKey(event: GodotInputEvent.Key): ResolvedKey? {
        val candidates = listOf(
            "physical_keycode" to event.physicalKeycode,
            "keycode" to event.keycode,
            "physical_scancode" to event.physicalScancode,
            "scancode" to event.scancode,
            "unicode" to event.unicode,
        )
        for ((field, value) in candidates) {
            if (value != null && value > 0) return ResolvedKey(value, field)
        }
        return null
    }

    /** Maps a Godot key/scancode constant to an OnCraft `InputControl.Key` name. */
    fun canonicalKey(code: Long): String? {
        asciiKey(code)?.let { return it }
        for (base in SPECIAL_BASES) {
            val offset = code - base
            if (offset in 0L..0xFFL) {
                SPECIAL_KEYS[offset.toInt()]?.let { return it }
            }
        }
        return null
    }

    fun gamepadButton(index: Int): String? = GAMEPAD_BUTTONS[index]

    fun gamepadAxis(index: Int): AxisTarget? = when (index) {
        0 -> AxisTarget.Stick("Left", "X")
        1 -> AxisTarget.Stick("Left", "Y")
        2 -> AxisTarget.Stick("Right", "X")
        3 -> AxisTarget.Stick("Right", "Y")
        4 -> AxisTarget.Trigger("LeftTrigger")
        5 -> AxisTarget.Trigger("RightTrigger")
        else -> null
    }

    fun mouseButton(index: Int): String? = MOUSE_BUTTONS[index]

    private val SPECIAL_BASES = longArrayOf(GODOT4_SPECIAL, GODOT3_SPECIAL)

    private fun asciiKey(code: Long): String? {
        if (code < 0 || code > 127) return null
        val value = code.toInt()
        return when {
            value == 32 -> "Space"
            value == 39 -> "Apostrophe"
            value == 44 -> "Comma"
            value == 45 -> "Minus"
            value == 46 -> "Period"
            value == 47 -> "Slash"
            value in 48..57 -> value.toChar().toString()
            value == 59 -> "Semicolon"
            value == 61 -> "Equal"
            value in 65..90 -> value.toChar().toString()
            value in 97..122 -> value.toChar().uppercaseChar().toString()
            value == 91 -> "BracketLeft"
            value == 92 -> "Backslash"
            value == 93 -> "BracketRight"
            value == 96 -> "QuoteLeft"
            else -> null
        }
    }

    private val SPECIAL_KEYS: Map<Int, String> = buildMap {
        put(0x01, "Escape")
        put(0x02, "Tab")
        put(0x03, "Backtab")
        put(0x04, "Backspace")
        put(0x05, "Enter")
        put(0x06, "NumpadEnter")
        put(0x07, "Insert")
        put(0x08, "Delete")
        put(0x09, "Pause")
        put(0x0A, "Print")
        put(0x0B, "SysReq")
        put(0x0C, "Clear")
        put(0x0D, "Home")
        put(0x0E, "End")
        put(0x0F, "Left")
        put(0x10, "Up")
        put(0x11, "Right")
        put(0x12, "Down")
        put(0x13, "PageUp")
        put(0x14, "PageDown")
        put(0x15, "Shift")
        put(0x16, "Ctrl")
        put(0x17, "Meta")
        put(0x18, "Alt")
        put(0x19, "CapsLock")
        put(0x1A, "NumLock")
        put(0x1B, "ScrollLock")
        for (index in 1..35) put(0x1B + index, "F$index")
        put(0x81, "NumpadMultiply")
        put(0x82, "NumpadDivide")
        put(0x83, "NumpadSubtract")
        put(0x84, "NumpadDecimal")
        put(0x85, "NumpadAdd")
        for (index in 0..9) put(0x86 + index, "Numpad$index")
    }

    private val GAMEPAD_BUTTONS: Map<Int, String> = mapOf(
        0 to "South",
        1 to "East",
        2 to "West",
        3 to "North",
        4 to "Back",
        5 to "Guide",
        6 to "Start",
        7 to "LeftStick",
        8 to "RightStick",
        9 to "LeftBumper",
        10 to "RightBumper",
        11 to "DPadUp",
        12 to "DPadDown",
        13 to "DPadLeft",
        14 to "DPadRight",
    )

    private val MOUSE_BUTTONS: Map<Int, String> = mapOf(
        1 to "Left",
        2 to "Right",
        3 to "Middle",
        4 to "WheelUp",
        5 to "WheelDown",
        6 to "WheelLeft",
        7 to "WheelRight",
        8 to "XButton1",
        9 to "XButton2",
    )
}
