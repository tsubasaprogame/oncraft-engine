package org.oncraft.migrate.godot

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GodotProjectParserTest {

    @Test
    fun `parses godot 4 project metadata and detects version`() {
        val project = parsedFixture()

        assertEquals(5, project.configVersion)
        assertEquals("4.x", project.detectedVersion.family)
        assertTrue(project.detectedVersion.evidence.contains("config_version=5"))
        assertEquals("Orion Drift", project.name)
        assertEquals("0.4.0", project.version)
        assertEquals("res://scenes/main.tscn", project.mainScene)
        assertEquals("res://icon.svg", project.icon)
        assertEquals(listOf("4.2", "GL Compatibility"), project.features)
        assertEquals(2, project.autoloads.size)
        assertEquals("AudioDirector", project.autoloads.first().name)
        assertTrue(project.autoloads.any { it.name == "GameState" && it.singleton })
        assertTrue(project.display.any { it.key == "window/size/viewport_width" && it.value == "1600" })
        assertTrue(
            project.rendering.any {
                it.key == "renderer/rendering_method" && it.value == "gl_compatibility"
            },
        )
        assertEquals(16, project.inputActions.size)
        assertEquals(20, project.eventCount)

        val moveLeft = project.inputActions.single { it.name == "move_left" }
        assertEquals(2, moveLeft.events.size)
        val key = moveLeft.events.first() as GodotInputEvent.Key
        assertEquals(65L, key.physicalKeycode)
        assertTrue(key.modifiers.isEmpty())
        val motion = moveLeft.events.last() as GodotInputEvent.JoypadMotion
        assertEquals(0, motion.axis)
        assertEquals(-1f, motion.axisValue)
    }

    @Test
    fun `parses godot 3 project using scancode fields`() {
        val project = parsedFixture("project-godot3.godot")

        assertEquals(4, project.configVersion)
        assertEquals("3.x", project.detectedVersion.family)
        assertTrue(project.detectedVersion.evidence.contains("config_version=4"))
        assertTrue(
            project.detectedVersion.evidence.any { it.contains("scancode") },
            "event field evidence should mention scancode: ${project.detectedVersion.evidence}",
        )
        assertEquals("Legacy Ranger", project.name)
        assertEquals(7, project.inputActions.size)
        assertEquals(8, project.eventCount)

        val forward = project.inputActions.single { it.name == "move_forward" }
        val key = forward.events.single() as GodotInputEvent.Key
        assertEquals(87L, key.scancode)
        assertEquals(87L, key.physicalScancode)
        assertNotNull(key.unicode)

        val pause = project.inputActions.single { it.name == "pause" }
        assertEquals(16_777_217L, (pause.events.single() as GodotInputEvent.Key).scancode)

        val modified = project.inputActions.single { it.name == "modified3" }
        assertEquals(listOf("Shift"), (modified.events.single() as GodotInputEvent.Key).modifiers)
    }

    @Test
    fun `multiline dictionaries and nested object arguments are parsed`() {
        val project = parsedFixture()
        val shoot = project.inputActions.single { it.name == "shoot" }
        val mouse = shoot.events.single() as GodotInputEvent.MouseButton
        assertEquals(1, mouse.buttonIndex)
        assertTrue(project.warnings.none { it.code == GodotWarningCode.MALFORMED_ACTION.name })
        assertTrue(project.warnings.none { it.code == GodotWarningCode.MALFORMED_EVENT.name })
    }

    @Test
    fun `duplicate input actions merge events and warn`() {
        val text = """
            config_version=5
            [input]
            dup={
            "deadzone": 0.5,
            "events": [Object(InputEventKey,"keycode":0,"physical_keycode":65)]
            }
            dup={
            "deadzone": 0.5,
            "events": [Object(InputEventKey,"keycode":0,"physical_keycode":68)]
            }
        """.trimIndent()

        val project = GodotProjectParser.parse(text, Path.of("project.godot"))

        assertEquals(1, project.inputActions.size)
        assertEquals(2, project.inputActions.single().events.size)
        assertTrue(
            project.warnings.any { it.code == GodotWarningCode.DUPLICATE_INPUT_ACTION.name },
        )
    }

    @Test
    fun `malformed and empty input sections produce warnings not crashes`() {
        val malformed = GodotProjectParser.parse(
            """
                config_version=5
                [input]
                broken=not_a_dict
            """.trimIndent(),
            Path.of("project.godot"),
        )
        assertEquals(0, malformed.inputActions.size)
        assertTrue(malformed.warnings.any { it.code == GodotWarningCode.MALFORMED_ACTION.name })

        val empty = GodotProjectParser.parse(
            """
                config_version=5
                [input]
            """.trimIndent(),
            Path.of("project.godot"),
        )
        assertEquals(0, empty.inputActions.size)
        assertTrue(empty.warnings.isEmpty())
    }

    @Test
    fun `detects version from event fields when config version is missing`() {
        val godot4 = GodotProjectParser.parse(
            """
                [input]
                probe={
                "deadzone": 0.5,
                "events": [Object(InputEventKey,"physical_keycode":65)]
                }
            """.trimIndent(),
            Path.of("project.godot"),
        )
        assertEquals("4.x", godot4.detectedVersion.family)
        assertTrue(
            godot4.detectedVersion.evidence.any { it.contains("physical_keycode") },
        )

        val godot3 = GodotProjectParser.parse(
            """
                [input]
                probe={
                "deadzone": 0.5,
                "events": [Object(InputEventKey,"scancode":65)]
                }
            """.trimIndent(),
            Path.of("project.godot"),
        )
        assertEquals("3.x", godot3.detectedVersion.family)
        assertTrue(godot3.detectedVersion.evidence.any { it.contains("scancode") })
    }

    @Test
    fun `unsupported event classes warn and are skipped`() {
        val text = """
            config_version=5
            [input]
            midi={
            "deadzone": 0.5,
            "events": [Object(InputEventMIDI,"channel":0,"message":0)]
            }
        """.trimIndent()

        val project = GodotProjectParser.parse(text, Path.of("project.godot"))

        assertEquals(1, project.inputActions.size)
        assertEquals(0, project.eventCount)
        assertTrue(project.warnings.any { it.code == GodotWarningCode.UNSUPPORTED_EVENT.name })
    }
}
