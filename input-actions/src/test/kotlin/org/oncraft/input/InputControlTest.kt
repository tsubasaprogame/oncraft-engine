package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InputControlTest {

    @Test
    fun `control names reject blank padding and control characters`() {
        assertFailsWith<IllegalArgumentException> { InputControl.Key("") }
        assertFailsWith<IllegalArgumentException> { InputControl.Key("   ") }
        assertFailsWith<IllegalArgumentException> { InputControl.Key(" W") }
        assertFailsWith<IllegalArgumentException> { InputControl.Key("W\n") }
        assertFailsWith<IllegalArgumentException> { InputControl.MouseButton("") }
        assertFailsWith<IllegalArgumentException> { InputControl.GamepadButton(" ") }
        assertFailsWith<IllegalArgumentException> { InputControl.GamepadAxis(" LeftTrigger") }
        assertFailsWith<IllegalArgumentException> { InputControl.GamepadStick(" ", StickAxis.X) }
    }

    @Test
    fun `controls expose stable ids and deterministic ordering`() {
        val key = InputControl.Key("W")
        val stick = InputControl.GamepadStick("Left", StickAxis.X)

        assertEquals("key:W", key.stableId)
        assertEquals("stick:Left:x", stick.stableId)
        assertTrue(key.isButton)
        assertTrue(!key.isAxis)
        assertTrue(stick.isAxis)
        assertTrue(!stick.isButton)

        val sorted = listOf(
            InputControl.MouseButton("Left"),
            InputControl.Key("W"),
            InputControl.GamepadAxis("LeftTrigger"),
            InputControl.GamepadButton("South"),
        ).sorted()

        assertEquals(
            listOf("axis:LeftTrigger", "key:W", "mouse:Left", "pad:South"),
            sorted.map { it.stableId },
        )
    }

    @Test
    fun `controls of different kinds with the same name are distinct`() {
        assertTrue(InputControl.Key("W") != InputControl.GamepadButton("W"))
        assertTrue(InputControl.GamepadAxis("Trigger") != InputControl.GamepadButton("Trigger"))
    }

    @Test
    fun `action ids reject blank values and order lexicographically`() {
        assertFailsWith<IllegalArgumentException> { ActionId("") }
        assertFailsWith<IllegalArgumentException> { ActionId(" jump") }
        assertFailsWith<IllegalArgumentException> { ActionId("jump\t") }

        assertEquals(
            listOf("jump", "move.back", "move.forward"),
            listOf(ActionId("move.forward"), ActionId("jump"), ActionId("move.back")).sorted().map { it.name },
        )
        assertEquals("jump", ActionId("jump").toString())
    }

    @Test
    fun `context ordering is descending priority then id`() {
        val contexts = listOf(
            InputContext("gameplay", priority = 0),
            InputContext("menu", priority = 1_000),
            InputContext("hud", priority = 100),
            InputContext("modal", priority = 2_000),
            InputContext("hud-b", priority = 100),
        ).sorted()

        assertEquals(
            listOf("modal", "menu", "hud", "hud-b", "gameplay"),
            contexts.map { it.id },
        )
        assertFailsWith<IllegalArgumentException> { InputContext(" ") }
    }

    @Test
    fun `binding scale and dead zone are validated`() {
        val key = InputControl.Key("W")
        val stick = InputControl.GamepadStick("Left", StickAxis.X)

        assertFailsWith<IllegalArgumentException> { ActionBinding(stick, scale = 0f) }
        assertFailsWith<IllegalArgumentException> { ActionBinding(stick, scale = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { ActionBinding(stick, deadZone = -0.1f) }
        assertFailsWith<IllegalArgumentException> { ActionBinding(stick, deadZone = 1f) }
        assertFailsWith<IllegalArgumentException> { ActionBinding(stick, deadZone = Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { ChordBinding(Chord.of(key, InputControl.Key("A")), scale = 0f) }
    }

    @Test
    fun `chords require two distinct buttons and canonicalize order`() {
        val a = InputControl.Key("A")
        val d = InputControl.Key("D")
        val stick = InputControl.GamepadStick("Left", StickAxis.X)

        assertFailsWith<InputException> { Chord(a, a) }
        assertFailsWith<InputException> { Chord(a, stick) }

        assertEquals(Chord.of(a, d), Chord.of(d, a))
        assertEquals(Chord.of(a, d).first, a)
    }
}
