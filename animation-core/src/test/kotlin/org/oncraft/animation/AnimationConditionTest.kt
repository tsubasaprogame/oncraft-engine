package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AnimationConditionTest {

    private val parameters = AnimationParameterSet(
        listOf(
            AnimationParameter.float("value", 2f),
            AnimationParameter.bool("grounded", true),
            AnimationParameter.string("stance", "run"),
        ),
    )

    @Test
    fun `numeric comparison operators`() {
        assertTrue(AnimationCondition.Numeric("value", NumericComparison.EQUALS, 2f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.Numeric("value", NumericComparison.EQUALS, 3f).isSatisfiedBy(parameters))

        assertTrue(AnimationCondition.Numeric("value", NumericComparison.NOT_EQUALS, 3f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.Numeric("value", NumericComparison.NOT_EQUALS, 2f).isSatisfiedBy(parameters))

        assertTrue(AnimationCondition.Numeric("value", NumericComparison.GREATER, 1f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.Numeric("value", NumericComparison.GREATER, 2f).isSatisfiedBy(parameters))

        assertTrue(AnimationCondition.Numeric("value", NumericComparison.GREATER_OR_EQUAL, 2f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.Numeric("value", NumericComparison.GREATER_OR_EQUAL, 3f).isSatisfiedBy(parameters))

        assertTrue(AnimationCondition.Numeric("value", NumericComparison.LESS, 3f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.Numeric("value", NumericComparison.LESS, 2f).isSatisfiedBy(parameters))

        assertTrue(AnimationCondition.Numeric("value", NumericComparison.LESS_OR_EQUAL, 2f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.Numeric("value", NumericComparison.LESS_OR_EQUAL, 1f).isSatisfiedBy(parameters))
    }

    @Test
    fun `boolean and string conditions compare exactly`() {
        assertTrue(AnimationCondition.BoolEquals("grounded", true).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.BoolEquals("grounded", false).isSatisfiedBy(parameters))
        assertTrue(AnimationCondition.StringEquals("stance", "run").isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.StringEquals("stance", "idle").isSatisfiedBy(parameters))
    }

    @Test
    fun `missing or mismatched parameters make a condition false`() {
        assertFalse(AnimationCondition.Numeric("absent", NumericComparison.EQUALS, 0f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.BoolEquals("absent", false).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.StringEquals("absent", "").isSatisfiedBy(parameters))

        assertFalse(AnimationCondition.Numeric("grounded", NumericComparison.EQUALS, 1f).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.BoolEquals("value", true).isSatisfiedBy(parameters))
        assertFalse(AnimationCondition.StringEquals("grounded", "true").isSatisfiedBy(parameters))
    }

    @Test
    fun `invalid condition structure is rejected at construction`() {
        assertFailsWith<AnimationException> {
            AnimationCondition.Numeric("value", NumericComparison.GREATER, Float.NaN)
        }
        assertFailsWith<AnimationException> {
            AnimationCondition.Numeric("value", NumericComparison.GREATER, Float.POSITIVE_INFINITY)
        }
        assertFailsWith<AnimationException> {
            AnimationCondition.Numeric(" ", NumericComparison.GREATER, 1f)
        }
        assertFailsWith<AnimationException> { AnimationCondition.BoolEquals(" ", true) }
        assertFailsWith<AnimationException> { AnimationCondition.StringEquals(" ", "x") }
    }

    @Test
    fun `non-finite thresholds reject at construction with a useful message`() {
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationCondition.Numeric("value", NumericComparison.LESS, Float.NEGATIVE_INFINITY)
            }.message.orEmpty(),
            "finite value",
        )
    }
}
