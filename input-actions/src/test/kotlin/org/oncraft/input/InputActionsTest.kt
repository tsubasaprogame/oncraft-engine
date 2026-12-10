package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputActionsTest {

    private val keyW = InputControl.Key("W")
    private val keyA = InputControl.Key("A")
    private val keyD = InputControl.Key("D")
    private val keySpace = InputControl.Key("Space")
    private val stickX = InputControl.GamepadStick("Left", StickAxis.X)
    private val stickY = InputControl.GamepadStick("Left", StickAxis.Y)
    private val trigger = InputControl.GamepadAxis("RightTrigger")

    private fun button(control: InputControl, isDown: Boolean = true): InputFrame =
        InputFrame.of(InputSignal.Button(control, isDown))

    private fun axis(control: InputControl, value: Float): InputFrame =
        InputFrame.of(InputSignal.Axis(control, value))

    @Test
    fun `button press hold and release produce one-tick edges and tick counters`() {
        val jump = ActionId("jump")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(jump)
            .bind("gameplay", jump, keySpace)
            .build()
        val input = InputActions(map)

        input.update(button(keySpace))
        val pressed = input.action(jump)
        assertTrue(pressed.isDown)
        assertTrue(pressed.wasPressed)
        assertFalse(pressed.wasReleased)
        assertEquals(1f, pressed.value)
        assertEquals(1, pressed.pressedTicks)
        assertEquals(0, pressed.releasedTicks)

        input.update(button(keySpace))
        val held = input.action(jump)
        assertTrue(held.isDown)
        assertFalse(held.wasPressed)
        assertEquals(2, held.pressedTicks)

        input.update(InputFrame.empty())
        val released = input.action(jump)
        assertFalse(released.isDown)
        assertTrue(released.wasReleased)
        assertEquals(0f, released.value)
        assertEquals(0, released.pressedTicks)
        assertEquals(1, released.releasedTicks)

        input.update(InputFrame.empty())
        val idle = input.action(jump)
        assertFalse(idle.wasReleased)
        assertEquals(2, idle.releasedTicks)
        assertEquals(4L, input.tick)
    }

    @Test
    fun `control state queries release stale controls`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("jump")
            .bind("gameplay", "jump", keySpace)
            .bind("gameplay", "jump", stickX)
            .build()
        val input = InputActions(map)

        input.update(button(keySpace))
        val down = input.control(keySpace)
        assertTrue(down.isDown)
        assertTrue(down.wasPressed)
        assertEquals(1f, down.value)

        input.update(InputFrame.empty())
        val released = input.control(keySpace)
        assertFalse(released.isDown)
        assertTrue(released.wasReleased)
        assertEquals(0f, released.value)

        input.update(InputFrame.empty())
        assertFalse(input.control(keySpace).wasReleased)
        assertEquals(0f, input.control(stickX).value)
        assertFalse(input.action("jump").isDown)
    }

    @Test
    fun `axis dead zone rescales inversion scales and clamps`() {
        val throttle = ActionId("throttle")
        val steer = ActionId("steer")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(throttle)
            .addAction(steer)
            .bind("gameplay", throttle, stickX, deadZone = 0.2f)
            .bind("gameplay", steer, stickX, scale = 0.5f, deadZone = 0.2f, invert = true)
            .build()
        val input = InputActions(map)

        input.update(axis(stickX, 0.1f))
        assertEquals(0f, input.action(throttle).value)
        assertFalse(input.action(throttle).isDown)
        assertEquals(0f, input.action(steer).value)

        input.update(axis(stickX, 0.6f))
        assertEquals(0.5f, input.action(throttle).value, 1e-6f)
        assertTrue(input.action(throttle).isDown)
        assertTrue(input.action(throttle).wasPressed)
        assertEquals(-0.25f, input.action(steer).value, 1e-6f)
        assertTrue(input.action(steer).isDown)

        input.update(axis(stickX, 4f))
        assertEquals(1f, input.action(throttle).value)
        assertEquals(-0.5f, input.action(steer).value)
        assertFalse(input.action(throttle).wasPressed)
    }

    @Test
    fun `multiple bindings use button OR and the largest absolute value`() {
        val move = ActionId("move.right")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(move)
            .bind("gameplay", move, keyW, scale = 0.5f)
            .bind("gameplay", move, keyD, scale = 0.8f)
            .build()
        val input = InputActions(map)

        input.update(InputFrame.of(InputSignal.Button(keyW, true), InputSignal.Button(keyD, true)))
        assertEquals(0.8f, input.action(move).value)
        assertTrue(input.action(move).isDown)

        input.update(InputFrame.of(InputSignal.Button(keyD, true)))
        assertTrue(input.action(move).isDown)
        assertFalse(input.action(move).wasPressed)
        assertEquals(0.8f, input.action(move).value)

        input.update(InputFrame.empty())
        assertFalse(input.action(move).isDown)
        assertTrue(input.action(move).wasReleased)
    }

    @Test
    fun `equal-magnitude contributions keep the first registered binding`() {
        val aim = ActionId("aim")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(aim)
            .bind("gameplay", aim, stickX)
            .bind("gameplay", aim, stickY)
            .build()
        val input = InputActions(map)

        input.update(InputFrame.of(InputSignal.Axis(stickX, 0.5f), InputSignal.Axis(stickY, -0.5f)))
        assertEquals(0.5f, input.action(aim).value)
    }

    @Test
    fun `button and axis bindings mix on one action`() {
        val fire = ActionId("fire")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(fire)
            .bind("gameplay", fire, keySpace)
            .bind("gameplay", fire, trigger)
            .build()
        val input = InputActions(map)

        input.update(axis(trigger, 0.7f))
        assertTrue(input.action(fire).isDown)
        assertEquals(0.7f, input.action(fire).value)

        input.update(InputFrame.of(InputSignal.Axis(trigger, 0.7f), InputSignal.Button(keySpace, true)))
        assertEquals(1f, input.action(fire).value)

        input.update(axis(trigger, 0.7f))
        assertTrue(input.action(fire).isDown)
        assertFalse(input.action(fire).wasReleased)
        assertEquals(0.7f, input.action(fire).value)
    }

    @Test
    fun `higher-priority context consumes controls and switching clears old state`() {
        val jump = ActionId("jump")
        val confirm = ActionId("menu.confirm")
        val map = InputMap.builder()
            .context("gameplay", priority = InputContext.GAMEPLAY_PRIORITY)
            .context(
                "menu",
                priority = InputContext.MENU_PRIORITY,
                enabledByDefault = false,
            )
            .addAction(jump)
            .addAction(confirm)
            .bind("gameplay", jump, keySpace)
            .bind("menu", confirm, keySpace)
            .build()
        val input = InputActions(map)

        input.update(button(keySpace))
        assertTrue(input.action(jump).isDown)

        input.enableContext("menu")
        input.update(button(keySpace))
        assertFalse(input.action(jump).isDown, "menu must hide the gameplay binding")
        assertFalse(input.action(jump).wasReleased, "context switch clears old edges")
        assertTrue(input.action(confirm).isDown)
        assertTrue(input.action(confirm).wasPressed)
        assertEquals("menu", input.activeContexts.first().id)

        input.disableContext("menu")
        input.update(button(keySpace))
        assertTrue(input.action(jump).isDown)
        assertTrue(input.action(jump).wasPressed)
        assertFalse(input.action(confirm).isDown)
    }

    @Test
    fun `axis controls follow context consumption too`() {
        val move = ActionId("move")
        val menuAxis = ActionId("menu.axis")
        val map = InputMap.builder()
            .context("gameplay")
            .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
            .addAction(move)
            .addAction(menuAxis)
            .bind("gameplay", move, stickX)
            .bind("menu", menuAxis, stickX)
            .build()
        val input = InputActions(map)

        input.enableContext("menu")
        input.update(axis(stickX, 0.5f))

        assertEquals(0f, input.action(move).value)
        assertEquals(0.5f, input.action(menuAxis).value)

        input.disableContext("menu")
        input.update(axis(stickX, 0.5f))
        assertEquals(0.5f, input.action(move).value)
        assertEquals(0f, input.action(menuAxis).value)
    }

    @Test
    fun `buffers last for the declared number of updates and clear on consume`() {
        val jump = ActionId("jump")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(jump)
            .bind("gameplay", jump, keySpace)
            .build()
        val input = InputActions(map)

        input.update(button(keySpace))
        assertTrue(input.bufferIfPressed(jump, 3))
        assertEquals(3, input.bufferedTicks(jump))

        input.update(InputFrame.empty())
        assertEquals(3, input.bufferedTicks(jump))
        assertTrue(input.consumeBuffered(jump))
        assertEquals(0, input.bufferedTicks(jump))
        assertFalse(input.consumeBuffered(jump))

        input.update(InputFrame.empty())
        input.buffer(jump, 2)
        input.update(InputFrame.empty())
        assertEquals(2, input.bufferedTicks(jump))
        input.update(InputFrame.empty())
        assertEquals(1, input.bufferedTicks(jump))
        input.update(InputFrame.empty())
        assertEquals(0, input.bufferedTicks(jump))
        assertFalse(input.consumeBuffered(jump))
    }

    @Test
    fun `bufferIfPressed ignores unpressed actions and invalid tick counts are rejected`() {
        val jump = ActionId("jump")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(jump)
            .bind("gameplay", jump, keySpace)
            .build()
        val input = InputActions(map)

        input.update(InputFrame.empty())
        assertFalse(input.bufferIfPressed(jump, 5))
        assertEquals(0, input.bufferedTicks(jump))

        input.update(button(keySpace))
        val invalid = assertFailsWith<InputException> { input.buffer(jump, 0) }
        assertEquals(InputErrorCode.INVALID_BUFFER, invalid.code)
    }

    @Test
    fun `active chord suppresses individual bindings on its controls`() {
        val left = ActionId("move.left")
        val right = ActionId("move.right")
        val dash = ActionId("dash")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(left)
            .addAction(right)
            .addAction(dash)
            .bind("gameplay", left, keyA)
            .bind("gameplay", right, keyD)
            .bindChord("gameplay", dash, keyA, keyD)
            .build()
        val input = InputActions(map)

        input.update(button(keyA))
        assertTrue(input.action(left).isDown)

        input.update(InputFrame.of(InputSignal.Button(keyA, true), InputSignal.Button(keyD, true)))
        assertTrue(input.action(dash).isDown)
        assertTrue(input.action(dash).wasPressed)
        assertEquals(1f, input.action(dash).value)
        assertFalse(input.action(left).isDown)
        assertTrue(input.action(left).wasReleased)
        assertFalse(input.action(right).isDown)

        input.update(button(keyA))
        assertFalse(input.action(dash).isDown)
        assertTrue(input.action(dash).wasReleased)
        assertTrue(input.action(left).isDown)
        assertTrue(input.action(left).wasPressed)
    }

    @Test
    fun `chord is inactive when a higher context owns one of its controls`() {
        val dash = ActionId("dash")
        val menuAction = ActionId("menu.action")
        val map = InputMap.builder()
            .context("gameplay")
            .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
            .addAction(dash)
            .addAction(menuAction)
            .bindChord("gameplay", dash, keyA, keyD)
            .bind("menu", menuAction, keyA)
            .build()
        val input = InputActions(map)

        input.enableContext("menu")
        input.update(InputFrame.of(InputSignal.Button(keyA, true), InputSignal.Button(keyD, true)))

        assertFalse(input.action(dash).isDown)
        assertTrue(input.action(menuAction).isDown)
    }

    @Test
    fun `unknown actions and contexts are rejected`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("jump")
            .bind("gameplay", "jump", keySpace)
            .build()
        val input = InputActions(map)

        val unknownAction = assertFailsWith<InputException> {
            input.action(ActionId("missing"))
        }
        assertEquals(InputErrorCode.UNKNOWN_ACTION, unknownAction.code)

        val unknownContext = assertFailsWith<InputException> {
            input.enableContext("missing")
        }
        assertEquals(InputErrorCode.UNKNOWN_CONTEXT, unknownContext.code)

        assertFalse(input.control(InputControl.Key("F13")).isDown)
    }

    @Test
    fun `same frame sequence produces identical states and diagnostics`() {
        fun buildMap(): InputMap = InputMap.builder()
            .context("gameplay", priority = 0)
            .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
            .addAction("jump")
            .addAction("aim")
            .addAction("dash")
            .addAction("menu.confirm")
            .bind("gameplay", "jump", keySpace)
            .bind("gameplay", "aim", stickX, deadZone = 0.15f)
            .bindChord("gameplay", "dash", keyA, keyD)
            .bind("menu", "menu.confirm", keySpace)
            .build()

        fun run(): Pair<List<ActionState>, String> {
            val input = InputActions(buildMap())
            val frames = listOf(
                InputFrame.of(InputSignal.Button(keySpace, true)),
                InputFrame.of(
                    InputSignal.Button(keySpace, true),
                    InputSignal.Axis(stickX, 0.7f),
                ),
                InputFrame.of(
                    InputSignal.Axis(stickX, -0.7f),
                    InputSignal.Button(keyA, true),
                    InputSignal.Button(keyD, true),
                ),
                InputFrame.empty(),
                InputFrame.of(InputSignal.Button(keySpace, true)),
            )
            frames.forEach(input::update)
            input.enableContext("menu")
            input.update(InputFrame.of(InputSignal.Button(keySpace, true)))

            val states = input.map.actionIds().map(input::action)
            return states to input.diagnostics().toText()
        }

        assertEquals(run(), run())
    }
}
