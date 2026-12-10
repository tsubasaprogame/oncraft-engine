package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputMapIntegrationTest {

    private val keyW = InputControl.Key("W")
    private val keySpace = InputControl.Key("Space")
    private val keyEnter = InputControl.Key("Enter")
    private val keyEscape = InputControl.Key("Escape")
    private val leftStickY = InputControl.GamepadStick("Left", StickAxis.Y)

    private fun button(control: InputControl, isDown: Boolean = true): InputFrame =
        InputFrame.of(InputSignal.Button(control, isDown))

    private fun axis(control: InputControl, value: Float): InputFrame =
        InputFrame.of(InputSignal.Axis(control, value))

    @Test
    fun `default config drives keyboard and gamepad actions across ticks`() {
        val input = InputActions(defaultInputMapConfig().toInputMap())

        input.update(InputFrame.empty())
        assertFalse(input.action("move_forward").isDown)

        input.update(button(keyW))
        val forward = input.action("move_forward")
        assertTrue(forward.isDown)
        assertTrue(forward.wasPressed)
        assertEquals(1f, forward.value)

        input.update(InputFrame.of(InputSignal.Button(keyW, true), InputSignal.Button(keySpace, true)))
        assertTrue(input.action("move_forward").isDown)
        assertFalse(input.action("move_forward").wasPressed)
        val handbrake = input.action("handbrake")
        assertTrue(handbrake.isDown)
        assertTrue(handbrake.wasPressed)

        input.update(InputFrame.empty())
        assertTrue(input.action("move_forward").wasReleased)
        assertTrue(input.action("handbrake").wasReleased)
        assertFalse(input.action("move_forward").isDown)

        input.update(axis(leftStickY, -0.8f))
        assertTrue(input.action("move_forward").isDown)
        assertTrue(input.action("move_forward").value > 0.5f)
        assertEquals(-0.7647059f, input.action("move_backward").value, 1e-6f)
    }

    @Test
    fun `menu context consumes escape and enter from gameplay`() {
        val input = InputActions(defaultInputMapConfig().toInputMap())

        input.update(button(keyEnter))
        assertFalse(input.action("ui_accept").isDown, "menu is disabled by default")

        input.enableContext("menu")
        input.update(button(keyEnter))
        assertTrue(input.action("ui_accept").isDown)
        assertTrue(input.action("ui_accept").wasPressed)

        input.update(button(keyEscape))
        assertTrue(input.action("ui_cancel").isDown)
        assertTrue(input.action("ui_cancel").wasPressed)
        assertFalse(input.action("pause").isDown, "higher-priority menu owns Escape")

        input.disableContext("menu")
        input.update(button(keyEscape))
        assertTrue(input.action("pause").isDown)
        assertTrue(input.action("pause").wasPressed)
        assertFalse(input.action("ui_cancel").isDown)
    }

    @Test
    fun `same frame sequence and remap produce identical deterministic output`() {
        fun run(): Pair<List<ActionState>, String> {
            val map = defaultInputMapConfig().toInputMap()
            val input = InputActions(map)
            val frames = listOf(
                InputFrame.empty(),
                button(keyW),
                InputFrame.of(InputSignal.Button(keyW, true), InputSignal.Button(keySpace, true)),
                InputFrame.of(
                    InputSignal.Axis(leftStickY, -0.6f),
                    InputSignal.Button(keySpace, true),
                ),
                InputFrame.empty(),
                button(keyEscape),
            )
            frames.forEach(input::update)
            input.enableContext("menu")
            input.update(button(keyEscape))
            input.disableContext("menu")
            input.update(button(keyEnter))
            return map.actionIds().map(input::action) to input.diagnostics().toText()
        }

        assertEquals(run(), run())

        val map = defaultInputMapConfig().toInputMap()
        val rebound = map.rebind("move_forward", "gameplay", keyW, InputControl.Key("Z"))
        val first = rebound.toConfig().toJson()
        val second = rebound.toConfig().toJson()
        assertEquals(first, second)
        assertTrue(InputMapConfig.fromJson(first).toInputMap().controls().contains(InputControl.Key("Z")))
        assertFalse(InputMapConfig.fromJson(first).toInputMap().controls().contains(keyW))
    }
}
