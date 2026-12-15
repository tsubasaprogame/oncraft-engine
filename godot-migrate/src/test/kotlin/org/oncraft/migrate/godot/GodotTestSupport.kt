package org.oncraft.migrate.godot

import org.oncraft.input.InputActionConfig
import org.oncraft.input.InputBindingConfig
import org.oncraft.input.InputContextConfig
import org.oncraft.input.InputControlConfig
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

private object FixtureLoader

internal fun fixtureText(name: String): String {
    val stream = FixtureLoader::class.java.getResourceAsStream("/fixtures/$name")
        ?: error("Missing test fixture /fixtures/$name")
    return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}

internal fun parsedFixture(
    fixture: String = "project.godot",
    sourceName: String = "project.godot",
): ParsedGodotProject = GodotProjectParser.parse(fixtureText(fixture), Path.of(sourceName))

internal fun convertedFixture(
    fixture: String = "project.godot",
    defaultContext: String = "gameplay",
): GodotInputConversion = GodotInputConverter.convert(parsedFixture(fixture), defaultContext)

internal fun writeFixtureProject(directory: Path, fixture: String = "project.godot") {
    Files.createDirectories(directory)
    Files.writeString(
        directory.resolve("project.godot"),
        fixtureText(fixture),
        Charsets.UTF_8,
    )
}

/** Copies `fixtures/scenes/<name>` into `<target>/scenes/<name>`. */
internal fun copySceneFixtures(target: Path, vararg names: String) {
    for (name in names) {
        val path = target.resolve("scenes").resolve(name)
        Files.createDirectories(path.parent)
        Files.writeString(path, fixtureText("scenes/$name"), Charsets.UTF_8)
    }
}

/** Copies `fixtures/scripts/<name>` into `<target>/scripts/<name>`. */
internal fun copyScriptFixtures(target: Path, vararg names: String) {
    for (name in names) {
        val path = target.resolve("scripts").resolve(name)
        Files.createDirectories(path.parent)
        Files.writeString(path, fixtureText("scripts/$name"), Charsets.UTF_8)
    }
}

internal data class CliResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

internal fun runCli(vararg args: String): CliResult {
    val stdout = ByteArrayOutputStream()
    val stderr = ByteArrayOutputStream()
    val exit = GodotMigrateCli(PrintStream(stdout), PrintStream(stderr)).run(arrayOf(*args))
    return CliResult(
        exitCode = exit,
        stdout = stdout.toString(Charsets.UTF_8),
        stderr = stderr.toString(Charsets.UTF_8),
    )
}

internal fun keyBinding(context: String, code: String): InputBindingConfig =
    InputBindingConfig(context, InputControlConfig.DEVICE_KEY, code = code)

internal fun mouseBinding(context: String, name: String): InputBindingConfig =
    InputBindingConfig(context, InputControlConfig.DEVICE_MOUSE_BUTTON, name = name)

internal fun gamepadButtonBinding(context: String, name: String): InputBindingConfig =
    InputBindingConfig(context, InputControlConfig.DEVICE_GAMEPAD_BUTTON, name = name)

internal fun stickBinding(
    context: String,
    name: String,
    axis: String,
    deadZone: Float,
    invert: Boolean,
): InputBindingConfig = InputBindingConfig(
    context,
    InputControlConfig.DEVICE_GAMEPAD_STICK,
    name = name,
    axis = axis,
    deadZone = deadZone,
    invert = invert,
)

internal fun gamepadAxisBinding(
    context: String,
    name: String,
    deadZone: Float,
    invert: Boolean = false,
): InputBindingConfig = InputBindingConfig(
    context,
    InputControlConfig.DEVICE_GAMEPAD_AXIS,
    name = name,
    deadZone = deadZone,
    invert = invert,
)

internal fun action(id: String, vararg bindings: InputBindingConfig): InputActionConfig =
    InputActionConfig(id, bindings.toList())

internal fun expectedFixtureConfig(): org.oncraft.input.InputMapConfig {
    val gameplay = "gameplay"
    val menu = "menu"
    return org.oncraft.input.InputMapConfig(
        contexts = listOf(
            InputContextConfig(menu, priority = 200, enabledByDefault = false),
            InputContextConfig(gameplay, priority = 100, enabledByDefault = true),
        ),
        actions = listOf(
            action(
                "aim_up",
                stickBinding(gameplay, "Left", "Y", deadZone = 0.15f, invert = true),
            ),
            action("dock", keyBinding(gameplay, "E")),
            action("empty_action"),
            action("fire", keyBinding(gameplay, "F")),
            action(
                "jump",
                keyBinding(gameplay, "Space"),
                gamepadButtonBinding(gameplay, "South"),
            ),
            action("map", keyBinding(gameplay, "M")),
            action("modified", keyBinding(gameplay, "B")),
            action(
                "move_left",
                keyBinding(gameplay, "A"),
                stickBinding(gameplay, "Left", "X", deadZone = 0.2f, invert = true),
            ),
            action(
                "move_right",
                keyBinding(gameplay, "D"),
                stickBinding(gameplay, "Left", "X", deadZone = 0.2f, invert = false),
            ),
            action(
                "pause",
                keyBinding(menu, "Escape"),
                gamepadButtonBinding(menu, "Start"),
            ),
            action("shoot", mouseBinding(gameplay, "Left")),
            action("target", keyBinding(gameplay, "Tab")),
            action(
                "trigger",
                gamepadAxisBinding(gameplay, "LeftTrigger", deadZone = 0.1f),
            ),
            action(
                "ui_accept",
                keyBinding(menu, "Enter"),
                gamepadButtonBinding(menu, "South"),
            ),
            action("unknown_key"),
            action("unknown_pad"),
        ),
    ).canonicalized()
}

internal fun defaultInputMapConfigForTest(): org.oncraft.input.InputMapConfig {
    val path = GodotMigrator.resolveDefaultMapPath(explicit = null, workingDirectory = Path.of("."))
    check(Files.isRegularFile(path)) { "Default input map not found at $path" }
    return org.oncraft.input.InputMapConfig.fromJson(Files.readString(path, Charsets.UTF_8))
}
