package org.oncraft.input

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputSettingsStoreTest {

    @TempDir
    lateinit var tempDir: Path

    private val keyW = InputControl.Key("W")
    private val keyZ = InputControl.Key("Z")

    @Test
    fun `profile replaces only overridden actions and keeps the rest`() {
        val default = defaultInputMapConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    "move_forward",
                    listOf(testBinding(code = "Z")),
                ),
                InputActionConfig("interact", emptyList()),
            ),
        )

        val merged = profile.applyTo(default)
        val map = merged.toInputMap()

        assertEquals(
            listOf(keyZ),
            map.action(ActionId("move_forward"))!!.bindingsIn("gameplay").map { it.control },
        )
        assertTrue(map.action(ActionId("interact"))!!.bindingsIn("gameplay").isEmpty())
        assertTrue(
            map.action(ActionId("handbrake"))!!.bindingsIn("gameplay")
                .any { it.control == InputControl.Key("Space") },
            "untouched actions keep their default bindings",
        )
        assertTrue(
            default.actions.first { it.id == "move_forward" }.bindings
                .any { it.code == "W" },
            "the default config is not mutated",
        )
    }

    @Test
    fun `profile rejects unknown duplicate and outdated overrides`() {
        val default = defaultInputMapConfig()

        assertInputError(InputErrorCode.UNKNOWN_ACTION) {
            InputProfile(
                overrides = listOf(InputActionConfig("missing", listOf(testBinding()))),
            ).applyTo(default)
        }

        assertInputError(InputErrorCode.DUPLICATE_ACTION) {
            InputProfile(
                overrides = listOf(
                    InputActionConfig("move_forward", listOf(testBinding(code = "Z"))),
                    InputActionConfig("move_forward", listOf(testBinding(code = "Q"))),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.UNSUPPORTED_VERSION) {
            InputProfile(version = 3).validate()
        }
        assertInputError(InputErrorCode.INVALID_CONFIG) {
            InputProfile(format = "other").validate()
        }
    }

    @Test
    fun `diff captures only changed actions and round trips`() {
        val default = defaultInputMapConfig()
        val settings = InputSettings(default)
        val rebound = settings.rebind(
            action = ActionId("move_forward"),
            context = "gameplay",
            oldControl = keyW,
            newControl = keyZ,
        )

        val profile = InputProfile.diff(default, rebound.activeConfig)
        assertEquals(listOf("move_forward"), profile.overrides.map { it.id })
        assertEquals(rebound.activeConfig, profile.applyTo(default))
        assertEquals(profile.overrides, profile.canonicalized().overrides)
    }

    @Test
    fun `profile replaces chord specs and diff round trips them`() {
        val keyA = InputControl.Key("A")
        val keyD = InputControl.Key("D")
        val keyE = InputControl.Key("E")
        val default = InputMap.builder()
            .context("gameplay")
            .addAction("move_left")
            .addAction("combo")
            .bind("gameplay", "move_left", keyA)
            .bindChordSpec("gameplay", "combo", ChordSpec.of(keyA, keyD, keyE))
            .build()
            .toConfig()

        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "combo",
                    chordSpecs = listOf(
                        InputChordSpecConfig(
                            context = "gameplay",
                            controls = listOf(
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A"),
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "D"),
                            ),
                            primary = InputControlConfig(
                                InputControlConfig.DEVICE_KEY,
                                code = "D",
                            ),
                        ),
                    ),
                ),
            ),
        )

        val merged = profile.applyTo(default)
        val map = merged.toInputMap()
        val combo = map.action(ActionId("combo"))!!
        assertEquals(1, combo.chordSpecs.size)
        val spec = combo.chordSpecs.single().binding.chordSpec
        assertEquals(listOf(keyA, keyD), spec.controls)
        assertEquals(keyD, spec.primary)

        val diff = InputProfile.diff(default, merged)
        assertEquals(listOf("combo"), diff.overrides.map { it.id })
        assertEquals(merged, diff.applyTo(default))
        assertEquals(profile.canonicalized().overrides, diff.canonicalized().overrides)
    }

    @Test
    fun `missing file loads the default map without creating files`() {
        val path = tempDir.resolve("input-profile.json")
        val store = InputSettingsStore(path)
        val default = defaultInputMapConfig()

        val result = store.loadResult(default)

        assertEquals(InputSettingsLoadStatus.MISSING, result.status)
        assertEquals(default.canonicalized(), result.settings.activeConfig)
        assertEquals(default.toInputMap().toConfig(), result.settings.map.toConfig())
        assertFalse(Files.exists(path))
    }

    @Test
    fun `save is atomic reloads deterministically and leaves no temp file`() {
        val path = tempDir.resolve("nested").resolve("input-profile.json")
        val store = InputSettingsStore(path)
        val default = defaultInputMapConfig()
        val settings = InputSettings(default).rebind(
            action = ActionId("move_forward"),
            context = "gameplay",
            oldControl = keyW,
            newControl = keyZ,
        )

        store.save(settings)

        assertTrue(Files.exists(path))
        assertFalse(Files.exists(path.resolveSibling("input-profile.json.tmp")))
        val firstBytes = Files.readString(path, Charsets.UTF_8)
        store.save(settings)
        assertEquals(firstBytes, Files.readString(path, Charsets.UTF_8))

        val loaded = store.loadResult(default)
        assertEquals(InputSettingsLoadStatus.LOADED, loaded.status)
        assertEquals(settings.activeConfig, loaded.settings.activeConfig)
        assertEquals(settings.map.toConfig(), loaded.settings.map.toConfig())
    }

    @Test
    fun `corrupt or unknown-action profile fails safely and keeps defaults and file`() {
        val path = tempDir.resolve("input-profile.json")
        val store = InputSettingsStore(path)
        val default = defaultInputMapConfig()

        Files.writeString(path, "{ not valid json", Charsets.UTF_8)
        val before = Files.readString(path, Charsets.UTF_8)
        val corrupt = store.loadResult(default)

        assertEquals(InputSettingsLoadStatus.INVALID, corrupt.status)
        assertEquals(default.canonicalized(), corrupt.settings.activeConfig)
        assertEquals(before, Files.readString(path, Charsets.UTF_8))

        val unknown = InputProfile(
            overrides = listOf(InputActionConfig("missing", listOf(testBinding()))),
        )
        Files.writeString(path, unknown.toJson(), Charsets.UTF_8)
        val unknownResult = store.loadResult(default)

        assertEquals(InputSettingsLoadStatus.INVALID, unknownResult.status)
        assertEquals(default.canonicalized(), unknownResult.settings.activeConfig)
        assertTrue(Files.exists(path))
    }

    @Test
    fun `reset drops overrides and delete removes the user file`() {
        val path = tempDir.resolve("input-profile.json")
        val store = InputSettingsStore(path)
        val default = defaultInputMapConfig()
        val settings = InputSettings(default).rebind(
            action = ActionId("move_forward"),
            context = "gameplay",
            oldControl = keyW,
            newControl = keyZ,
        )

        store.save(settings)
        assertEquals(settings, settings.withMap(settings.map))
        assertEquals(InputProfile.EMPTY, settings.reset().profile)
        assertEquals(default.canonicalized(), settings.reset().activeConfig)

        assertTrue(store.delete())
        assertFalse(Files.exists(path))
        assertFalse(store.delete())
    }
}
