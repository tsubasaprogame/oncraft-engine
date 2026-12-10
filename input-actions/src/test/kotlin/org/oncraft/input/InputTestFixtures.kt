package org.oncraft.input

import java.nio.file.Files
import java.nio.file.Path

internal fun defaultInputMapPath(): Path {
    val moduleRelative = Path.of("..", "config", "input-map.json")
    return if (Files.exists(moduleRelative)) moduleRelative else Path.of("config", "input-map.json")
}

internal fun defaultInputMapConfig(): InputMapConfig =
    InputMapConfig.fromJson(Files.readString(defaultInputMapPath(), Charsets.UTF_8))

internal fun testBinding(
    context: String = "gameplay",
    code: String = "W",
    scale: Float = 1f,
    deadZone: Float = 0f,
    invert: Boolean = false,
): InputBindingConfig = InputBindingConfig(
    context = context,
    device = InputControlConfig.DEVICE_KEY,
    code = code,
    scale = scale,
    deadZone = deadZone,
    invert = invert,
)

internal fun assertInputError(
    expected: InputErrorCode,
    block: () -> Unit,
): InputException {
    val error = kotlin.test.assertFailsWith<InputException> { block() }
    kotlin.test.assertEquals(expected, error.code, error.message)
    return error
}
