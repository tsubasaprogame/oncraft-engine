package org.oncraft.migrate.godot

import org.oncraft.input.ActionId
import org.oncraft.input.InputActionConfig
import org.oncraft.input.InputBindingConfig
import org.oncraft.input.InputContextConfig
import org.oncraft.input.InputControlConfig
import org.oncraft.input.InputMapConfig

/** Per-action conversion result used by the report. */
data class ConvertedGodotAction(
    val name: String,
    val context: String,
    val eventCount: Int,
    val bindingCount: Int,
    val skippedEventCount: Int,
    val warningCount: Int,
)

/** Result of converting a parsed project into an `oncraft.input-map` v1 document. */
data class GodotInputConversion(
    val config: InputMapConfig,
    val actions: List<ConvertedGodotAction>,
    val warnings: List<MigrationWarning>,
    val eventCount: Int,
    val bindingCount: Int,
    val skippedEventCount: Int,
)

/**
 * Converts Godot input actions into canonical OnCraft bindings.
 *
 * The conversion is intentionally lossy where the OnCraft schema has no
 * equivalent: modified keys keep the base key and produce a warning, unknown
 * controls are reported and skipped, and analog dead zones are attached only to
 * analog bindings. No event is ever guessed.
 */
object GodotInputConverter {
    const val MENU_CONTEXT: String = "menu"
    const val GAMEPLAY_CONTEXT: String = "gameplay"

    fun convert(
        project: ParsedGodotProject,
        defaultContext: String = GAMEPLAY_CONTEXT,
    ): GodotInputConversion {
        require(defaultContext.isNotBlank()) { "default context must not be blank" }
        require(defaultContext == defaultContext.trim()) {
            "default context must not have surrounding whitespace: '$defaultContext'"
        }

        val warnings = ArrayList(project.warnings)
        val actions = ArrayList<InputActionConfig>()
        val actionReports = ArrayList<ConvertedGodotAction>()
        var bindingCount = 0
        var skippedEvents = 0

        for (action in project.inputActions) {
            val actionId = try {
                ActionId(action.name)
            } catch (error: IllegalArgumentException) {
                warnings += MigrationWarning(
                    GodotWarningCode.INVALID_ACTION_ID,
                    action = action.name,
                    line = action.line,
                    message = "Action name '${action.name}' is not a valid OnCraft action id; " +
                        "the action was skipped (${error.message})",
                )
                skippedEvents += action.events.size
                actionReports += ConvertedGodotAction(
                    name = action.name,
                    context = contextFor(action.name, defaultContext),
                    eventCount = action.events.size,
                    bindingCount = 0,
                    skippedEventCount = action.events.size,
                    warningCount = warnings.count { it.action == action.name },
                )
                continue
            }

            val context = contextFor(action.name, defaultContext)
            val bindings = LinkedHashSet<InputBindingConfig>()
            var actionSkipped = 0
            val analogDeadZone = normalizedDeadZone(
                raw = action.deadZone,
                action = action.name,
                line = action.line,
                warnings = warnings,
                enabled = action.events.any { it is GodotInputEvent.JoypadMotion },
            )

            for (event in action.events) {
                val produced = when (event) {
                    is GodotInputEvent.Key -> convertKey(event, action, context, warnings)
                    is GodotInputEvent.JoypadButton ->
                        convertJoypadButton(event, action, context, warnings)

                    is GodotInputEvent.JoypadMotion ->
                        convertJoypadMotion(event, action, context, analogDeadZone, warnings)

                    is GodotInputEvent.MouseButton ->
                        convertMouseButton(event, action, context, warnings)
                }
                if (produced == null) {
                    actionSkipped += 1
                } else if (!bindings.add(produced)) {
                    warnings += MigrationWarning(
                        GodotWarningCode.DUPLICATE_EVENT,
                        action = action.name,
                        line = action.line,
                        message = "Event maps to an already present binding " +
                            "'${produced.toControl().stableId}'; duplicate skipped",
                    )
                    actionSkipped += 1
                }
            }

            bindingCount += bindings.size
            skippedEvents += actionSkipped
            actions += InputActionConfig(actionId.name, bindings.toList())
            actionReports += ConvertedGodotAction(
                name = action.name,
                context = context,
                eventCount = action.events.size,
                bindingCount = bindings.size,
                skippedEventCount = actionSkipped,
                warningCount = warnings.count { it.action == action.name },
            )
        }

        val config = InputMapConfig(
            contexts = contextsFor(defaultContext),
            actions = actions,
        ).canonicalized()

        return GodotInputConversion(
            config = config,
            actions = actionReports.sortedBy { it.name },
            warnings = warnings.sortedWith(WARNING_ORDER),
            eventCount = project.eventCount,
            bindingCount = bindingCount,
            skippedEventCount = skippedEvents,
        )
    }

    /**
     * Adds OnCraft default actions that the Godot project does not declare.
     * Existing converted actions win, so a project keeps its own bindings.
     */
    fun mergeDefaults(
        converted: InputMapConfig,
        defaults: InputMapConfig,
    ): InputMapConfig {
        val contexts = LinkedHashMap<String, InputContextConfig>()
        for (context in converted.contexts) contexts[context.id] = context
        for (context in defaults.contexts) contexts.putIfAbsent(context.id, context)

        val actions = LinkedHashMap<String, InputActionConfig>()
        for (action in converted.actions) actions[action.id] = action
        for (action in defaults.actions) actions.putIfAbsent(action.id, action)

        return InputMapConfig(
            contexts = contexts.values.toList(),
            actions = actions.values.toList(),
        ).canonicalized()
    }

    /** Contexts declared by every conversion: the target context plus `menu`. */
    fun contextsFor(defaultContext: String): List<InputContextConfig> =
        if (defaultContext == MENU_CONTEXT) {
            listOf(InputContextConfig(MENU_CONTEXT, priority = 200, enabledByDefault = true))
        } else {
            listOf(
                InputContextConfig(defaultContext, priority = 100, enabledByDefault = true),
                InputContextConfig(MENU_CONTEXT, priority = 200, enabledByDefault = false),
            )
        }

    /** `ui_*`, `pause` and `cancel` belong to the menu context. */
    fun contextFor(actionName: String, defaultContext: String): String {
        val lower = actionName.lowercase()
        return if (lower.startsWith("ui_") || lower == "pause" || lower == "cancel") {
            MENU_CONTEXT
        } else {
            defaultContext
        }
    }

    private fun convertKey(
        event: GodotInputEvent.Key,
        action: GodotInputAction,
        context: String,
        warnings: MutableList<MigrationWarning>,
    ): InputBindingConfig? {
        if (event.modifiers.isNotEmpty()) {
            warnings += MigrationWarning(
                GodotWarningCode.MODIFIERS_IGNORED,
                action = action.name,
                line = action.line,
                message = "Modifiers ${event.modifiers.joinToString("+")} are not representable " +
                    "in oncraft.input-map v1; the base key is kept",
            )
        }
        val resolved = GodotControlMapping.resolveKey(event)
        if (resolved == null) {
            warnings += MigrationWarning(
                GodotWarningCode.MISSING_KEY_CODE,
                action = action.name,
                line = action.line,
                message = "InputEventKey has no non-zero key code; event skipped",
            )
            return null
        }
        val name = GodotControlMapping.canonicalKey(resolved.code)
        if (name == null) {
            warnings += MigrationWarning(
                GodotWarningCode.UNSUPPORTED_KEY,
                action = action.name,
                line = action.line,
                message = "Key code ${resolved.code} (${resolved.sourceField}) has no canonical " +
                    "OnCraft name; event skipped",
            )
            return null
        }
        return InputBindingConfig(
            context = context,
            device = InputControlConfig.DEVICE_KEY,
            code = name,
        )
    }

    private fun convertJoypadButton(
        event: GodotInputEvent.JoypadButton,
        action: GodotInputAction,
        context: String,
        warnings: MutableList<MigrationWarning>,
    ): InputBindingConfig? {
        val name = GodotControlMapping.gamepadButton(event.buttonIndex)
        if (name == null) {
            warnings += MigrationWarning(
                GodotWarningCode.UNSUPPORTED_GAMEPAD_BUTTON,
                action = action.name,
                line = action.line,
                message = "Joypad button index ${event.buttonIndex} has no canonical OnCraft " +
                    "name; event skipped",
            )
            return null
        }
        return InputBindingConfig(
            context = context,
            device = InputControlConfig.DEVICE_GAMEPAD_BUTTON,
            name = name,
        )
    }

    private fun convertJoypadMotion(
        event: GodotInputEvent.JoypadMotion,
        action: GodotInputAction,
        context: String,
        deadZone: Float,
        warnings: MutableList<MigrationWarning>,
    ): InputBindingConfig? {
        val target = GodotControlMapping.gamepadAxis(event.axis)
        if (target == null) {
            warnings += MigrationWarning(
                GodotWarningCode.UNSUPPORTED_GAMEPAD_AXIS,
                action = action.name,
                line = action.line,
                message = "Joypad axis ${event.axis} has no canonical OnCraft mapping; event skipped",
            )
            return null
        }
        if (event.axisValue == 0f) {
            warnings += MigrationWarning(
                GodotWarningCode.AMBIGUOUS_AXIS_VALUE,
                action = action.name,
                line = action.line,
                message = "Joypad axis ${event.axis} has axis_value 0.0; direction is ambiguous, " +
                    "event skipped",
            )
            return null
        }
        val invert = event.axisValue < 0f
        return when (target) {
            is GodotControlMapping.AxisTarget.Stick -> InputBindingConfig(
                context = context,
                device = InputControlConfig.DEVICE_GAMEPAD_STICK,
                name = target.name,
                axis = target.axis,
                deadZone = deadZone,
                invert = invert,
            )

            is GodotControlMapping.AxisTarget.Trigger -> InputBindingConfig(
                context = context,
                device = InputControlConfig.DEVICE_GAMEPAD_AXIS,
                name = target.name,
                deadZone = deadZone,
                invert = invert,
            )
        }
    }

    private fun convertMouseButton(
        event: GodotInputEvent.MouseButton,
        action: GodotInputAction,
        context: String,
        warnings: MutableList<MigrationWarning>,
    ): InputBindingConfig? {
        val name = GodotControlMapping.mouseButton(event.buttonIndex)
        if (name == null) {
            warnings += MigrationWarning(
                GodotWarningCode.UNSUPPORTED_MOUSE_BUTTON,
                action = action.name,
                line = action.line,
                message = "Mouse button index ${event.buttonIndex} has no canonical OnCraft " +
                    "name; event skipped",
            )
            return null
        }
        return InputBindingConfig(
            context = context,
            device = InputControlConfig.DEVICE_MOUSE_BUTTON,
            name = name,
        )
    }

    private fun normalizedDeadZone(
        raw: Float,
        action: String,
        line: Int,
        warnings: MutableList<MigrationWarning>,
        enabled: Boolean,
    ): Float {
        if (!enabled) return 0f
        if (!raw.isFinite() || raw < 0f) {
            warnings += MigrationWarning(
                GodotWarningCode.DEADZONE_CLAMPED,
                action = action,
                line = line,
                message = "Dead zone $raw is outside 0.0..1.0; using 0.0",
            )
            return 0f
        }
        if (raw >= 1f) {
            warnings += MigrationWarning(
                GodotWarningCode.DEADZONE_CLAMPED,
                action = action,
                line = line,
                message = "Dead zone $raw is outside 0.0..1.0; using 0.999",
            )
            return 0.999f
        }
        return raw
    }

    private val WARNING_ORDER: Comparator<MigrationWarning> = compareBy(
        { it.code },
        { it.action.orEmpty() },
        { it.line ?: 0 },
        { it.message },
    )
}
