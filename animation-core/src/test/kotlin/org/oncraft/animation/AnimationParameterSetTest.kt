package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimationParameterSetTest {

    private fun parameters(): AnimationParameterSet = AnimationParameterSet(
        listOf(
            AnimationParameter.float("speed", 1.5f),
            AnimationParameter.bool("grounded", true),
            AnimationParameter.string("stance", "idle"),
        ),
    )

    @Test
    fun `defaults are readable and reset restores them`() {
        val parameters = parameters()

        assertEquals(listOf("speed", "grounded", "stance"), parameters.names)
        assertEquals(AnimationParameterType.FLOAT, parameters.typeOf("speed"))
        assertEquals(AnimationParameterType.BOOL, parameters.typeOf("grounded"))
        assertEquals(AnimationParameterType.STRING, parameters.typeOf("stance"))
        assertEquals(1.5f, parameters.getFloat("speed"))
        assertTrue(parameters.getBool("grounded"))
        assertEquals("idle", parameters.getString("stance"))

        parameters.setFloat("speed", 4f)
        parameters.setBool("grounded", false)
        parameters.setString("stance", "run")
        assertEquals(4f, parameters.getFloat("speed"))
        assertFalse(parameters.getBool("grounded"))
        assertEquals("run", parameters.getString("stance"))

        parameters.reset()
        assertEquals(1.5f, parameters.getFloat("speed"))
        assertTrue(parameters.getBool("grounded"))
        assertEquals("idle", parameters.getString("stance"))
    }

    @Test
    fun `unknown names and type mismatches throw`() {
        val parameters = parameters()

        assertContains(
            assertFailsWith<AnimationException> { parameters.getFloat("absent") }.message.orEmpty(),
            "no parameter named 'absent'",
        )
        assertContains(
            assertFailsWith<AnimationException> { parameters.getBool("speed") }.message.orEmpty(),
            "has type FLOAT, not BOOL",
        )
        assertContains(
            assertFailsWith<AnimationException> { parameters.setFloat("grounded", 1f) }.message.orEmpty(),
            "declared BOOL",
        )
        assertContains(
            assertFailsWith<AnimationException> { parameters.setString("absent", "x") }.message.orEmpty(),
            "no parameter named 'absent'",
        )
    }

    @Test
    fun `non-finite values are rejected on declaration and on set`() {
        assertFailsWith<AnimationException> {
            AnimationParameterSet(listOf(AnimationParameter.float("speed", Float.NaN)))
        }
        assertFailsWith<AnimationException> {
            AnimationParameterSet(listOf(AnimationParameter.float("speed", Float.POSITIVE_INFINITY)))
        }

        val parameters = parameters()
        assertFailsWith<AnimationException> { parameters.setFloat("speed", Float.NaN) }
        assertFailsWith<AnimationException> { parameters.setFloat("speed", Float.NEGATIVE_INFINITY) }
    }

    @Test
    fun `duplicate declarations are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationParameterSet(
                    listOf(
                        AnimationParameter.float("speed"),
                        AnimationParameter.bool("speed"),
                    ),
                )
            }.message.orEmpty(),
            "Duplicate animation parameter name 'speed'",
        )
    }

    @Test
    fun `blank names and mismatched defaults are rejected`() {
        assertFailsWith<AnimationException> { AnimationParameter.float(" ") }
        assertFailsWith<AnimationException> {
            AnimationParameter(
                name = "speed",
                type = AnimationParameterType.FLOAT,
                defaultValue = AnimationParameterValue.BoolValue(true),
            )
        }
    }

    @Test
    fun `parameter sets do not share state`() {
        val first = parameters()
        val second = parameters()

        first.setFloat("speed", 9f)
        second.setFloat("speed", 2f)

        assertEquals(9f, first.getFloat("speed"))
        assertEquals(2f, second.getFloat("speed"))

        first.reset()
        assertEquals(1.5f, first.getFloat("speed"))
        assertEquals(2f, second.getFloat("speed"))
    }

    @Test
    fun `orNull lookups return null for missing or mismatched parameters`() {
        val parameters = parameters()

        assertNull(parameters.floatOrNull("absent"))
        assertNull(parameters.floatOrNull("grounded"))
        assertNull(parameters.boolOrNull("speed"))
        assertNull(parameters.stringOrNull("speed"))
        assertEquals(1.5f, parameters.floatOrNull("speed"))
        assertTrue(parameters.boolOrNull("grounded") == true)
        assertEquals("idle", parameters.stringOrNull("stance"))
    }
}
