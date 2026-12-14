package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChordSpecActionsTest {

    private val keyA = InputControl.Key("A")
    private val keyD = InputControl.Key("D")
    private val keyE = InputControl.Key("E")
    private val shift = InputControl.Key("Shift")
    private val space = InputControl.Key("Space")

    private fun frame(vararg controls: InputControl): InputFrame =
        InputFrame.of(*controls.map { InputSignal.Button(it, true) }.toTypedArray())

    @Test
    fun `spec is active while every control is held and suppresses individual bindings`() {
        val combo = ActionId("combo")
        val left = ActionId("move.left")
        val right = ActionId("move.right")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(combo)
            .addAction(left)
            .addAction(right)
            .bind("gameplay", left, keyA)
            .bind("gameplay", right, keyD)
            .bindChordSpec("gameplay", combo, ChordSpec.of(keyA, keyD, keyE))
            .build()
        val input = InputActions(map)

        input.update(frame(keyA))
        assertTrue(input.action(left).isDown)
        assertFalse(input.action(combo).isDown)

        // Two of three controls: still inactive.
        input.update(frame(keyA, keyD))
        assertFalse(input.action(combo).isDown)
        assertTrue(input.action(left).isDown)
        assertTrue(input.action(right).isDown)

        // All three: combo fires and both individual bindings are suppressed.
        input.update(frame(keyA, keyD, keyE))
        assertTrue(input.action(combo).isDown)
        assertTrue(input.action(combo).wasPressed)
        assertEquals(1f, input.action(combo).value)
        assertFalse(input.action(left).isDown)
        assertTrue(input.action(left).wasReleased)
        assertFalse(input.action(right).isDown)

        // Releasing one control releases the spec; the individual binding presses again.
        input.update(frame(keyA, keyD))
        assertFalse(input.action(combo).isDown)
        assertTrue(input.action(combo).wasReleased)
        assertTrue(input.action(left).isDown)
        assertTrue(input.action(left).wasPressed)
    }

    @Test
    fun `spec without primary follows the normal completion edge like a chord`() {
        val dash = ActionId("dash")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(dash)
            .bindChordSpec("gameplay", dash, ChordSpec.of(keyA, keyD))
            .build()
        val input = InputActions(map)

        input.update(frame(keyA))
        assertFalse(input.action(dash).isDown)

        input.update(frame(keyA, keyD))
        assertTrue(input.action(dash).isDown)
        assertTrue(input.action(dash).wasPressed)

        input.update(frame(keyA, keyD))
        assertFalse(input.action(dash).wasPressed)

        input.update(InputFrame.empty())
        assertTrue(input.action(dash).wasReleased)
    }

    @Test
    fun `primary edge fires when the primary is newly pressed while the rest are held`() {
        val grapple = ActionId("grapple")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(grapple)
            .bindChordSpec("gameplay", grapple, ChordSpec(listOf(shift, space), primary = space))
            .build()
        val input = InputActions(map)

        // Shift alone: inactive.
        input.update(frame(shift))
        assertFalse(input.action(grapple).isDown)

        // Space pressed last: primary is fresh, rest held -> press edge.
        input.update(frame(shift, space))
        assertTrue(input.action(grapple).isDown)
        assertTrue(input.action(grapple).wasPressed)

        // Still held: no new edge.
        input.update(frame(shift, space))
        assertTrue(input.action(grapple).isDown)
        assertFalse(input.action(grapple).wasPressed)

        // Release space: action releases; shift alone keeps it inactive.
        input.update(frame(shift))
        assertFalse(input.action(grapple).isDown)
        assertTrue(input.action(grapple).wasReleased)

        // Press space again while shift is held: fresh primary edge.
        input.update(frame(shift, space))
        assertTrue(input.action(grapple).isDown)
        assertTrue(input.action(grapple).wasPressed)
    }

    @Test
    fun `completing a primary spec with a non-primary control emits no press edge`() {
        val grapple = ActionId("grapple")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(grapple)
            .bindChordSpec("gameplay", grapple, ChordSpec(listOf(shift, space), primary = space))
            .build()
        val input = InputActions(map)

        // Space (the primary) is pressed first, shift completes the spec later.
        input.update(frame(space))
        assertFalse(input.action(grapple).isDown)

        input.update(frame(space, shift))
        assertTrue(input.action(grapple).isDown, "the spec is active once all controls are held")
        assertFalse(input.action(grapple).wasPressed, "the edge follows the primary, not completion")

        // Holding both keeps the state stable without edges.
        input.update(frame(space, shift))
        assertTrue(input.action(grapple).isDown)
        assertFalse(input.action(grapple).wasPressed)

        // Releasing shift and re-pressing it does not create a new edge either.
        input.update(frame(space))
        assertTrue(input.action(grapple).wasReleased)
        input.update(frame(space, shift))
        assertTrue(input.action(grapple).isDown)
        assertFalse(input.action(grapple).wasPressed)
    }

    @Test
    fun `spec scale and invert apply to the action value`() {
        val dash = ActionId("dash")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction(dash)
            .bindChordSpec(
                "gameplay",
                dash,
                ChordSpec.of(keyA, keyD),
                scale = 0.5f,
                invert = true,
            )
            .build()
        val input = InputActions(map)

        input.update(frame(keyA, keyD))
        assertTrue(input.action(dash).isDown)
        assertEquals(-0.5f, input.action(dash).value)
    }

    @Test
    fun `spec is inactive when a higher context owns one of its controls`() {
        val combo = ActionId("combo")
        val menuAction = ActionId("menu.action")
        val map = InputMap.builder()
            .context("gameplay")
            .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
            .addAction(combo)
            .addAction(menuAction)
            .bindChordSpec("gameplay", combo, ChordSpec.of(keyA, keyD))
            .bind("menu", menuAction, keyA)
            .build()
        val input = InputActions(map)

        input.enableContext("menu")
        input.update(frame(keyA, keyD))

        assertFalse(input.action(combo).isDown)
        assertTrue(input.action(menuAction).isDown)
    }

    @Test
    fun `binary chord and equal spec without primary share duplicate detection`() {
        val error = assertFailsWith<InputException> {
            InputMap.builder()
                .context("gameplay")
                .addAction("dash")
                .bindChord("gameplay", "dash", keyA, keyD)
                .bindChordSpec("gameplay", "dash", ChordSpec.of(keyA, keyD))
                .build()
        }
        assertEquals(InputErrorCode.DUPLICATE_BINDING, error.code)

        // The same spec with a different primary is a distinct binding.
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("dash")
            .bindChord("gameplay", "dash", keyA, keyD)
            .bindChordSpec("gameplay", "dash", ChordSpec(listOf(keyA, keyD), primary = keyA))
            .build()
        assertEquals(1, map.action(ActionId("dash"))!!.chords.size)
        assertEquals(1, map.action(ActionId("dash"))!!.chordSpecs.size)
    }
}