package org.oncraft.migrate.godot

import org.junit.jupiter.api.Test
import org.oncraft.input.ActionId
import org.oncraft.input.InputControl
import org.oncraft.input.InputMapConfig
import org.oncraft.input.InputMapJson
import org.oncraft.input.StickAxis
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GodotInputConverterTest {

    @Test
    fun `godot 4 fixture converts to the exact canonical input map`() {
        val conversion = convertedFixture()

        assertEquals(20, conversion.eventCount)
        assertEquals(18, conversion.bindingCount)
        assertEquals(2, conversion.skippedEventCount)
        assertEquals(
            InputMapJson.write(expectedFixtureConfig()),
            InputMapJson.write(conversion.config),
        )
        assertEquals(
            listOf("MODIFIERS_IGNORED", "UNSUPPORTED_GAMEPAD_BUTTON", "UNSUPPORTED_KEY"),
            conversion.warnings.map { it.code },
        )

        val map = conversion.config.toInputMap()
        val moveLeft = map.action(ActionId("move_left"))!!
        assertTrue(moveLeft.bindingsIn("gameplay").any { it.control == InputControl.Key("A") })
        assertTrue(
            moveLeft.bindingsIn("gameplay").any {
                it.control == InputControl.GamepadStick("Left", StickAxis.X) &&
                    it.deadZone == 0.2f &&
                    it.invert
            },
        )
        val aimUp = map.action(ActionId("aim_up"))!!
        assertTrue(
            aimUp.bindingsIn("gameplay").single().let {
                it.control == InputControl.GamepadStick("Left", StickAxis.Y) &&
                    it.invert &&
                    it.deadZone == 0.15f
            },
        )
        assertTrue(
            map.action(ActionId("trigger"))!!.bindingsIn("gameplay").single().control ==
                InputControl.GamepadAxis("LeftTrigger"),
        )
        assertTrue(
            map.action(ActionId("shoot"))!!.bindingsIn("gameplay").single().control ==
                InputControl.MouseButton("Left"),
        )
    }

    @Test
    fun `godot 3 fixture maps scancode constants and older modifier fields`() {
        val project = parsedFixture("project-godot3.godot")
        val conversion = GodotInputConverter.convert(project)
        val map = conversion.config.toInputMap()

        assertEquals("3.x", project.detectedVersion.family)
        assertEquals(8, conversion.eventCount)
        assertEquals(7, conversion.bindingCount)
        assertEquals(1, conversion.skippedEventCount)
        assertEquals(
            listOf("MODIFIERS_IGNORED", "UNSUPPORTED_KEY"),
            conversion.warnings.map { it.code },
        )
        assertTrue(
            map.action(ActionId("move_forward"))!!.bindingsIn("gameplay")
                .single().control == InputControl.Key("W"),
        )
        assertTrue(
            map.action(ActionId("move_backward"))!!.bindingsIn("gameplay")
                .single().control == InputControl.Key("S"),
        )
        assertTrue(
            map.action(ActionId("pause"))!!.bindingsIn("menu")
                .single().control == InputControl.Key("Escape"),
        )
        assertTrue(
            map.action(ActionId("fire"))!!.bindingsIn("gameplay")
                .single().control == InputControl.MouseButton("Left"),
        )
        assertTrue(
            map.action(ActionId("modified3"))!!.bindingsIn("gameplay")
                .single().control == InputControl.Key("A"),
        )
        assertEquals(0, map.action(ActionId("unknown3"))!!.bindings.size)
    }

    @Test
    fun `godot 3 scancode physical scancode and unicode fields are accepted independently`() {
        val text = """
            config_version=4
            [input]
            scancode_only={
            "deadzone": 0.5,
            "events": [Object(InputEventKey,"scancode":87)]
            }
            physical_only={
            "deadzone": 0.5,
            "events": [Object(InputEventKey,"physical_scancode":83)]
            }
            unicode_only={
            "deadzone": 0.5,
            "events": [Object(InputEventKey,"unicode":97)]
            }
        """.trimIndent()

        val map = GodotInputConverter.convert(
            GodotProjectParser.parse(text, Path.of("project.godot")),
        ).config.toInputMap()

        assertTrue(
            map.action(ActionId("scancode_only"))!!.bindingsIn("gameplay")
                .single().control == InputControl.Key("W"),
        )
        assertTrue(
            map.action(ActionId("physical_only"))!!.bindingsIn("gameplay")
                .single().control == InputControl.Key("S"),
        )
        assertTrue(
            map.action(ActionId("unicode_only"))!!.bindingsIn("gameplay")
                .single().control == InputControl.Key("A"),
        )
    }

    @Test
    fun `default and menu contexts follow action names`() {
        val conversion = convertedFixture()
        assertEquals(listOf("menu", "gameplay"), conversion.config.contexts.map { it.id })

        assertEquals("menu", GodotInputConverter.contextFor("ui_accept", "gameplay"))
        assertEquals("menu", GodotInputConverter.contextFor("pause", "gameplay"))
        assertEquals("menu", GodotInputConverter.contextFor("cancel", "gameplay"))
        assertEquals("gameplay", GodotInputConverter.contextFor("fire", "gameplay"))
        assertEquals("driving", GodotInputConverter.contextFor("throttle", "driving"))

        val driving = convertedFixture(defaultContext = "driving")
        assertEquals(listOf("menu", "driving"), driving.config.contexts.map { it.id })
        assertEquals("driving", driving.actions.single { it.name == "move_left" }.context)
        assertEquals("menu", driving.actions.single { it.name == "ui_accept" }.context)
        assertTrue(
            driving.config.actions.single { it.id == "move_left" }
                .bindings.all { it.context == "driving" },
        )
    }

    @Test
    fun `merge default keeps converted actions and adds missing defaults`() {
        val converted = convertedFixture().config
        val merged = GodotInputConverter.mergeDefaults(converted, defaultInputMapConfigForTest())
            .toInputMap()

        val moveForward = merged.action(ActionId("move_forward"))
        assertNotNull(moveForward)
        assertTrue(moveForward.bindingsIn("gameplay").any { it.control == InputControl.Key("W") })
        assertNotNull(merged.action(ActionId("jump")))
        assertEquals(
            converted.toInputMap().action(ActionId("jump"))!!.bindings,
            merged.action(ActionId("jump"))!!.bindings,
        )
        assertEquals(26, merged.actionIds().size)
    }

    @Test
    fun `unknown controls warn and never produce bindings`() {
        val text = """
            config_version=5
            [input]
            probe={
            "deadzone": 0.5,
            "events": [
            Object(InputEventKey,"physical_keycode":999999),
            Object(InputEventJoypadButton,"button_index":42),
            Object(InputEventJoypadMotion,"axis":9,"axis_value":1.0),
            Object(InputEventMouseButton,"button_index":99),
            Object(InputEventJoypadMotion,"axis":0,"axis_value":0.0)
            ]
            }
            missing_fields={
            "deadzone": 0.5,
            "events": [
            Object(InputEventKey),
            Object(InputEventJoypadButton),
            Object(InputEventJoypadMotion)
            ]
            }
        """.trimIndent()

        val conversion = GodotInputConverter.convert(
            GodotProjectParser.parse(text, Path.of("project.godot")),
        )

        assertEquals(0, conversion.bindingCount)
        assertEquals(6, conversion.skippedEventCount)
        val codes = conversion.warnings.map { it.code }.toSet()
        assertTrue("UNSUPPORTED_KEY" in codes)
        assertTrue("UNSUPPORTED_GAMEPAD_BUTTON" in codes)
        assertTrue("UNSUPPORTED_GAMEPAD_AXIS" in codes)
        assertTrue("UNSUPPORTED_MOUSE_BUTTON" in codes)
        assertTrue("AMBIGUOUS_AXIS_VALUE" in codes)
        assertTrue("MISSING_KEY_CODE" in codes)
        assertTrue("MISSING_BUTTON_INDEX" in codes)
        assertTrue("MISSING_AXIS" in codes)
        assertEquals(0, conversion.config.toInputMap().action(ActionId("probe"))!!.bindings.size)
    }

    @Test
    fun `dead zone is attached only to analog bindings and clamped`() {
        val text = """
            config_version=5
            [input]
            analog={
            "deadzone": 1.5,
            "events": [Object(InputEventJoypadMotion,"axis":0,"axis_value":1.0)]
            }
            keyboard={
            "deadzone": 0.5,
            "events": [Object(InputEventKey,"physical_keycode":87)]
            }
        """.trimIndent()

        val conversion = GodotInputConverter.convert(
            GodotProjectParser.parse(text, Path.of("project.godot")),
        )
        val map = conversion.config.toInputMap()

        assertEquals(
            0.999f,
            map.action(ActionId("analog"))!!.bindingsIn("gameplay").single().deadZone,
        )
        assertEquals(
            0f,
            map.action(ActionId("keyboard"))!!.bindingsIn("gameplay").single().deadZone,
        )
        assertTrue(conversion.warnings.any { it.code == GodotWarningCode.DEADZONE_CLAMPED.name })
    }

    @Test
    fun `generated map round trips through canonical json and builds an InputMap`() {
        val conversion = convertedFixture()
        val json = conversion.config.toJson()
        val reloaded = InputMapConfig.fromJson(json)

        assertEquals(InputMapJson.write(conversion.config), InputMapJson.write(reloaded))
        assertEquals(
            conversion.config.toInputMap().actionIds(),
            reloaded.toInputMap().actionIds(),
        )
    }
}
