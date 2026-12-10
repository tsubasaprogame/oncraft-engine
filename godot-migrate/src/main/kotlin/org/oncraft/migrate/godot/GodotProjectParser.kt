package org.oncraft.migrate.godot

import java.nio.file.Files
import java.nio.file.Path

/**
 * Forgiving `project.godot` parser.
 *
 * Supports Godot 3.x and 4.x: `config_version` 4/5, `scancode` /
 * `physical_scancode` (3.x) and `keycode` / `physical_keycode` (4.x). Godot
 * serializes input actions as a dictionary containing a `deadzone` float and an
 * `events` array of `Object(InputEvent…)` constructors in both versions.
 */
object GodotProjectParser {
    private const val DEFAULT_DEADZONE = 0.5f

    fun parseFile(path: Path): ParsedGodotProject =
        parse(Files.readString(path, Charsets.UTF_8), path)

    fun parse(text: String, source: Path): ParsedGodotProject {
        val document = GodotConfigFormat.read(text)
        val warnings = ArrayList<MigrationWarning>()
        for (line in document.malformedLines) {
            warnings += MigrationWarning(
                GodotWarningCode.MALFORMED_LINE,
                action = null,
                line = line,
                message = "Line $line does not contain a key=value entry and was ignored",
            )
        }

        fun applicationValue(key: String): String? =
            document.entries.lastOrNull { it.section == "application" && it.key == key }?.value

        val configVersion = document.entries
            .lastOrNull { it.section == null && it.key == "config_version" }
            ?.let { GodotConfigFormat.parseLong(it.value)?.toInt() }

        val features = GodotConfigFormat.parseStringArray(applicationValue("config/features"))
        val autoloads = document.entries
            .filter { it.section == "autoload" }
            .map { entry ->
                val raw = GodotConfigFormat.unquote(entry.value)
                val singleton = raw.startsWith("*")
                GodotAutoload(
                    name = entry.key,
                    path = if (singleton) raw.substring(1) else raw,
                    singleton = singleton,
                )
            }
            .sortedBy { it.name }

        val display = document.entries
            .filter { it.section == "display" }
            .map { GodotSetting(it.key, GodotConfigFormat.unquote(it.value)) }
            .sortedBy { it.key }
        val rendering = document.entries
            .filter { it.section == "rendering" }
            .map { GodotSetting(it.key, GodotConfigFormat.unquote(it.value)) }
            .sortedBy { it.key }

        val input = parseInput(
            document.entries.filter { it.section == "input" },
            warnings,
        )
        val sections = document.entries.mapNotNull { it.section }.distinct()

        return ParsedGodotProject(
            source = source,
            configVersion = configVersion,
            name = applicationValue("config/name")?.let(GodotConfigFormat::unquote),
            version = applicationValue("config/version")?.let(GodotConfigFormat::unquote),
            features = features,
            mainScene = applicationValue("run/main_scene")?.let(GodotConfigFormat::unquote),
            icon = applicationValue("config/icon")?.let(GodotConfigFormat::unquote),
            autoloads = autoloads,
            display = display,
            rendering = rendering,
            inputActions = input.actions,
            sections = sections,
            detectedVersion = detectVersion(configVersion, features, input.actions),
            warnings = warnings,
        )
    }

    private data class ParsedInput(
        val actions: List<GodotInputAction>,
        val warnings: List<MigrationWarning>,
    )

    private fun parseInput(
        entries: List<GodotConfigEntry>,
        warnings: MutableList<MigrationWarning>,
    ): ParsedInput {
        val actions = LinkedHashMap<String, MutableAction>()
        for (entry in entries) {
            val dictionary = GodotConfigFormat.parseDictionary(entry.value)
            if (dictionary == null) {
                warnings += MigrationWarning(
                    GodotWarningCode.MALFORMED_ACTION,
                    action = entry.key,
                    line = entry.line,
                    message = "Action '${entry.key}' is not a dictionary; the action was skipped",
                )
                continue
            }
            val deadZone = GodotConfigFormat.parseFloat(dictionary["deadzone"]) ?: DEFAULT_DEADZONE
            val events = ArrayList<GodotInputEvent>()
            val eventsRaw = dictionary["events"]
            if (eventsRaw == null) {
                warnings += MigrationWarning(
                    GodotWarningCode.MALFORMED_ACTION,
                    action = entry.key,
                    line = entry.line,
                    message = "Action '${entry.key}' has no 'events' array; it stays unbound",
                )
            } else {
                val array = eventsRaw.trim()
                if (!array.startsWith("[") || !array.endsWith("]")) {
                    warnings += MigrationWarning(
                        GodotWarningCode.MALFORMED_ACTION,
                        action = entry.key,
                        line = entry.line,
                        message = "Action '${entry.key}' has a malformed 'events' array; it stays unbound",
                    )
                } else {
                    for (rawEvent in GodotConfigFormat.splitTopLevel(
                        array.substring(1, array.length - 1),
                    )) {
                        parseEvent(rawEvent, entry.key, entry.line, warnings)?.let(events::add)
                    }
                }
            }

            val existing = actions[entry.key]
            if (existing != null) {
                warnings += MigrationWarning(
                    GodotWarningCode.DUPLICATE_INPUT_ACTION,
                    action = entry.key,
                    line = entry.line,
                    message = "Action '${entry.key}' is declared more than once; events were merged",
                )
                existing.events += events
            } else {
                actions[entry.key] = MutableAction(entry.key, deadZone, events, entry.line)
            }
        }
        return ParsedInput(
            actions = actions.values.map { GodotInputAction(it.name, it.deadZone, it.events, it.line) },
            warnings = warnings,
        )
    }

    private fun parseEvent(
        raw: String,
        action: String,
        line: Int,
        warnings: MutableList<MigrationWarning>,
    ): GodotInputEvent? {
        val text = raw.trim()
        if (text.isEmpty() || text == "null") return null
        if (!text.startsWith("Object(") || !text.endsWith(")")) {
            warnings += MigrationWarning(
                GodotWarningCode.MALFORMED_EVENT,
                action = action,
                line = line,
                message = "Event '$text' is not an Object(...) constructor and was skipped",
            )
            return null
        }
        val arguments = GodotConfigFormat.splitTopLevel(
            text.substring("Object(".length, text.length - 1),
        )
        val className = arguments.firstOrNull()?.trim().orEmpty()
        val properties = LinkedHashMap<String, String>()
        for (argument in arguments.drop(1)) {
            val colon = GodotConfigFormat.findTopLevel(argument, ':')
            if (colon <= 0) continue
            properties[GodotConfigFormat.unquote(argument.substring(0, colon))] =
                argument.substring(colon + 1).trim()
        }

        return when (className) {
            "InputEventKey" -> GodotInputEvent.Key(
                physicalKeycode = GodotConfigFormat.parseLong(properties["physical_keycode"]),
                keycode = GodotConfigFormat.parseLong(properties["keycode"]),
                physicalScancode = GodotConfigFormat.parseLong(properties["physical_scancode"]),
                scancode = GodotConfigFormat.parseLong(properties["scancode"]),
                unicode = GodotConfigFormat.parseLong(properties["unicode"]),
                modifiers = buildList {
                    if (properties.isTrue("shift_pressed", "shift")) add("Shift")
                    if (properties.isTrue("ctrl_pressed", "control")) add("Ctrl")
                    if (properties.isTrue("alt_pressed", "alt")) add("Alt")
                    if (properties.isTrue("meta_pressed", "meta", "command")) add("Meta")
                },
            )

            "InputEventJoypadButton" -> {
                val index = GodotConfigFormat.parseLong(properties["button_index"])?.toInt()
                if (index == null) {
                    warnings += MigrationWarning(
                        GodotWarningCode.MISSING_BUTTON_INDEX,
                        action = action,
                        line = line,
                        message = "InputEventJoypadButton has no valid 'button_index'; event skipped",
                    )
                    null
                } else {
                    GodotInputEvent.JoypadButton(index)
                }
            }

            "InputEventJoypadMotion" -> {
                val axis = GodotConfigFormat.parseLong(properties["axis"])?.toInt()
                if (axis == null) {
                    warnings += MigrationWarning(
                        GodotWarningCode.MISSING_AXIS,
                        action = action,
                        line = line,
                        message = "InputEventJoypadMotion has no valid 'axis'; event skipped",
                    )
                    null
                } else {
                    GodotInputEvent.JoypadMotion(
                        axis = axis,
                        axisValue = GodotConfigFormat.parseFloat(properties["axis_value"]) ?: 1f,
                    )
                }
            }

            "InputEventMouseButton" -> {
                val index = GodotConfigFormat.parseLong(properties["button_index"])?.toInt()
                if (index == null) {
                    warnings += MigrationWarning(
                        GodotWarningCode.MISSING_BUTTON_INDEX,
                        action = action,
                        line = line,
                        message = "InputEventMouseButton has no valid 'button_index'; event skipped",
                    )
                    null
                } else {
                    GodotInputEvent.MouseButton(index)
                }
            }

            else -> {
                warnings += MigrationWarning(
                    GodotWarningCode.UNSUPPORTED_EVENT,
                    action = action,
                    line = line,
                    message = if (className.isEmpty()) {
                        "Event has no class name; event skipped"
                    } else {
                        "Event class '$className' is not supported; event skipped"
                    },
                )
                null
            }
        }
    }

    private fun detectVersion(
        configVersion: Int?,
        features: List<String>,
        actions: List<GodotInputAction>,
    ): DetectedGodotVersion {
        val evidence = ArrayList<String>()
        var family: String? = null

        when (configVersion) {
            5 -> {
                family = "4.x"
                evidence += "config_version=5"
            }

            4 -> {
                family = "3.x"
                evidence += "config_version=4"
            }

            null -> Unit
            else -> evidence += "config_version=$configVersion"
        }

        val featureVersion = features.firstOrNull { it.matches(Regex("^\\d+(\\.\\d+)*$")) }
        val featureMajor = featureVersion?.substringBefore('.')
        if (featureMajor == "4" || featureMajor == "3") {
            evidence += "config/features=$featureVersion"
            if (family == null) family = "$featureMajor.x"
        }

        var sawV4Fields = false
        var sawV3Fields = false
        for (action in actions) {
            for (event in action.events) {
                if (event !is GodotInputEvent.Key) continue
                if (event.physicalKeycode != null || event.keycode != null) sawV4Fields = true
                if (event.physicalScancode != null || event.scancode != null) sawV3Fields = true
            }
        }
        if (sawV4Fields) evidence += "InputEventKey.physical_keycode/keycode"
        if (sawV3Fields) evidence += "InputEventKey.physical_scancode/scancode"
        if (family == null) {
            family = when {
                sawV4Fields -> "4.x"
                sawV3Fields -> "3.x"
                else -> null
            }
        }

        return if (family == null) {
            DetectedGodotVersion.UNKNOWN.copy(evidence = evidence)
        } else {
            DetectedGodotVersion(family, evidence)
        }
    }

    private data class MutableAction(
        val name: String,
        val deadZone: Float,
        val events: MutableList<GodotInputEvent>,
        val line: Int,
    )
}

private fun Map<String, String>.isTrue(vararg keys: String): Boolean =
    keys.any { this[it] == "true" }
