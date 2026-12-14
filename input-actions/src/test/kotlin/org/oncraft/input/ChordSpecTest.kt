package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ChordSpecTest {

    private val keyA = InputControl.Key("A")
    private val keyB = InputControl.Key("B")
    private val keyC = InputControl.Key("C")
    private val keyD = InputControl.Key("D")
    private val stickX = InputControl.GamepadStick("Left", StickAxis.X)
    private val trigger = InputControl.GamepadAxis("RightTrigger")

    private fun assertInvalid(block: () -> Unit) {
        val error = assertFailsWith<InputException> { block() }
        assertEquals(InputErrorCode.INVALID_CHORD, error.code, error.message)
    }

    @Test
    fun `specs require at least two distinct button controls`() {
        assertInvalid { ChordSpec(listOf(keyA)) }
        assertInvalid { ChordSpec(listOf(keyA, keyA)) }
        assertInvalid { ChordSpec(listOf(keyA, keyA, keyB)) }
    }

    @Test
    fun `specs reject axis controls`() {
        assertInvalid { ChordSpec(listOf(keyA, stickX)) }
        assertInvalid { ChordSpec(listOf(keyA, trigger)) }
    }

    @Test
    fun `primary must be a member of the control set`() {
        assertInvalid { ChordSpec(listOf(keyA, keyB), primary = keyC) }
    }

    @Test
    fun `primary is optional and may be any member`() {
        val withoutPrimary = ChordSpec(listOf(keyA, keyB))
        assertNull(withoutPrimary.primary)
        assertEquals(keyB, ChordSpec(listOf(keyA, keyB), primary = keyB).primary)
        assertEquals(keyA, ChordSpec(listOf(keyA, keyB), primary = keyA).primary)
    }

    @Test
    fun `of canonicalizes control order by stableId regardless of argument order`() {
        assertEquals(
            listOf(keyA, keyB, keyC),
            ChordSpec.of(keyC, keyA, keyB).controls,
        )
        assertEquals(
            ChordSpec.of(keyA, keyB, keyC),
            ChordSpec.of(keyB, keyC, keyA),
        )
        assertEquals(
            keyB,
            ChordSpec.of(keyC, keyA, keyB, primary = keyB).primary,
        )
    }

    @Test
    fun `bindings validate scale and keep the spec reference`() {
        val spec = ChordSpec.of(keyA, keyB, primary = keyA)
        val binding = ChordSpecBinding(spec)
        assertEquals(spec, binding.chordSpec)
        assertEquals(1f, binding.scale)
        assertEquals(false, binding.invert)

        val error = assertFailsWith<InputException> {
            ChordSpecBinding(spec, scale = 0f)
        }
        assertEquals(InputErrorCode.INVALID_BINDING, error.code)
    }

    @Test
    fun `scoped bindings keep context and binding`() {
        val scoped = ScopedChordSpecBinding(
            contextId = "gameplay",
            binding = ChordSpecBinding(ChordSpec.of(keyA, keyB)),
        )
        assertEquals("gameplay", scoped.contextId)
        assertEquals(listOf(keyA, keyB), scoped.binding.chordSpec.controls)
    }
}