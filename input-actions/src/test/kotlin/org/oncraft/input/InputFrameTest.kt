package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputFrameTest {

    private val keyW = InputControl.Key("W")
    private val stickX = InputControl.GamepadStick("Left", StickAxis.X)

    @Test
    fun `axes are finite and clamped while buttons keep their state`() {
        val frame = InputFrame.builder()
            .button(keyW)
            .axis(stickX, 2.5f)
            .build()

        assertTrue(frame.isDown(keyW))
        assertEquals(1f, frame.axisValue(stickX))

        val negative = InputFrame.of(InputSignal.Axis(stickX, -4f))
        assertEquals(-1f, negative.axisValue(stickX))
        assertFalse(negative.contains(keyW))
        assertFalse(negative.isDown(keyW))
    }

    @Test
    fun `non-finite axis values are rejected`() {
        assertFailsWith<InputException> { InputSignal.Axis(stickX, Float.NaN) }
        assertFailsWith<InputException> { InputSignal.Axis(stickX, Float.POSITIVE_INFINITY) }
        assertFailsWith<InputException> { InputFrame.builder().axis(stickX, Float.NEGATIVE_INFINITY) }
    }

    @Test
    fun `signal kind must match the control kind`() {
        assertFailsWith<InputException> { InputSignal.Button(stickX, true) }
        assertFailsWith<InputException> { InputSignal.Axis(keyW, 0.5f) }
        assertFailsWith<InputException> { InputFrame.builder().button(stickX) }
        assertFailsWith<InputException> { InputFrame.builder().axis(keyW, 0.5f) }
    }

    @Test
    fun `duplicate controls in one frame are rejected`() {
        val duplicateButton = assertFailsWith<InputException> {
            InputFrame.builder().button(keyW, true).button(keyW, false)
        }
        assertEquals(InputErrorCode.DUPLICATE_SIGNAL, duplicateButton.code)

        val duplicateAxis = assertFailsWith<InputException> {
            InputFrame.builder().axis(stickX, 0.1f).axis(stickX, 0.2f)
        }
        assertEquals(InputErrorCode.DUPLICATE_SIGNAL, duplicateAxis.code)
    }

    @Test
    fun `signals have a stable order independent of insertion order`() {
        val first = InputFrame.builder()
            .axis(InputControl.GamepadStick("Right", StickAxis.Y), -0.5f)
            .button(InputControl.Key("Space"))
            .button(InputControl.Key("A"))
            .build()

        val second = InputFrame.builder()
            .button(InputControl.Key("A"))
            .button(InputControl.Key("Space"))
            .axis(InputControl.GamepadStick("Right", StickAxis.Y), -0.5f)
            .build()

        assertEquals(first.signals(), second.signals())
        assertEquals(
            listOf("key:A", "key:Space", "stick:Right:y"),
            first.signals().map { it.control.stableId },
        )
    }

    @Test
    fun `empty frame reports neutral controls`() {
        val empty = InputFrame.empty()

        assertFalse(empty.isDown(keyW))
        assertEquals(0f, empty.axisValue(stickX))
        assertTrue(empty.signals().isEmpty())
        assertTrue(empty.buttonControls().isEmpty())
    }
}
