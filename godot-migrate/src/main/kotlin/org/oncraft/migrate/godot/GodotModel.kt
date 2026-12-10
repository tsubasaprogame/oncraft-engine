package org.oncraft.migrate.godot

import java.nio.file.Path

/** Stable warning codes emitted by the Godot migration tool. */
enum class GodotWarningCode {
    MALFORMED_LINE,
    MALFORMED_ACTION,
    MALFORMED_EVENT,
    DUPLICATE_INPUT_ACTION,
    DUPLICATE_EVENT,
    UNSUPPORTED_EVENT,
    UNSUPPORTED_KEY,
    UNSUPPORTED_GAMEPAD_BUTTON,
    UNSUPPORTED_GAMEPAD_AXIS,
    UNSUPPORTED_MOUSE_BUTTON,
    MISSING_KEY_CODE,
    MISSING_BUTTON_INDEX,
    MISSING_AXIS,
    AMBIGUOUS_AXIS_VALUE,
    MODIFIERS_IGNORED,
    DEADZONE_CLAMPED,
    INVALID_ACTION_ID,
}

/**
 * A migration diagnostic. Warnings never abort parsing: the affected event or
 * action is reported and skipped so the rest of the project still converts.
 */
data class MigrationWarning(
    val code: String,
    val action: String? = null,
    val line: Int? = null,
    val message: String,
) {
    internal constructor(code: GodotWarningCode, action: String?, line: Int?, message: String) :
        this(code.name, action, line, message)
}

/** Engine generation detected from `config_version`, features or event fields. */
data class DetectedGodotVersion(
    val family: String,
    val evidence: List<String>,
) {
    companion object {
        val UNKNOWN: DetectedGodotVersion = DetectedGodotVersion("unknown", emptyList())
    }
}

data class GodotAutoload(
    val name: String,
    val path: String,
    val singleton: Boolean,
)

data class GodotSetting(
    val key: String,
    val value: String,
)

/** Raw `[input]` event, before control mapping. */
sealed interface GodotInputEvent {
    data class Key(
        val physicalKeycode: Long?,
        val keycode: Long?,
        val physicalScancode: Long?,
        val scancode: Long?,
        val unicode: Long?,
        val modifiers: List<String>,
    ) : GodotInputEvent

    data class JoypadButton(val buttonIndex: Int) : GodotInputEvent

    data class JoypadMotion(val axis: Int, val axisValue: Float) : GodotInputEvent

    data class MouseButton(val buttonIndex: Int) : GodotInputEvent
}

data class GodotInputAction(
    val name: String,
    val deadZone: Float,
    val events: List<GodotInputEvent>,
    val line: Int,
)

/** Fully parsed `project.godot`, independent of the conversion step. */
data class ParsedGodotProject(
    val source: Path,
    val configVersion: Int?,
    val name: String?,
    val version: String?,
    val features: List<String>,
    val mainScene: String?,
    val icon: String?,
    val autoloads: List<GodotAutoload>,
    val display: List<GodotSetting>,
    val rendering: List<GodotSetting>,
    val inputActions: List<GodotInputAction>,
    val sections: List<String>,
    val detectedVersion: DetectedGodotVersion,
    val warnings: List<MigrationWarning>,
) {
    val eventCount: Int get() = inputActions.sumOf { it.events.size }
}
