package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

class AnimationStateMachineValidationTest {

    private val skeleton = Skeleton(listOf(Bone("root")))

    private val clip = AnimationClip(
        name = "clip",
        durationSeconds = 1f,
        channels = listOf(
            BoneChannel(0, translation = listOf(VectorKey(0f, Vec3.ZERO))),
        ),
    )

    private val idle = AnimationState("idle", clip)

    @Test
    fun `empty state lists are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationStateMachine(skeleton, emptyList(), "idle")
            }.message.orEmpty(),
            "at least one state",
        )
    }

    @Test
    fun `duplicate state names are rejected`() {
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationStateMachine(skeleton, listOf(idle, AnimationState("idle", clip)), "idle")
            }.message.orEmpty(),
            "Duplicate animation state name 'idle'",
        )
    }

    @Test
    fun `initial state must exist`() {
        assertContains(
            assertFailsWith<AnimationException> {
                AnimationStateMachine(skeleton, listOf(idle), "walk")
            }.message.orEmpty(),
            "initial state 'walk' does not exist",
        )
    }

    @Test
    fun `transition endpoints must exist`() {
        val walk = AnimationState("walk", clip)

        assertContains(
            assertFailsWith<AnimationException> {
                AnimationStateMachine(
                    skeleton,
                    listOf(idle, walk),
                    "idle",
                    listOf(AnimationTransition("idle", "run")),
                )
            }.message.orEmpty(),
            "target state 'run' does not exist",
        )

        assertContains(
            assertFailsWith<AnimationException> {
                AnimationStateMachine(
                    skeleton,
                    listOf(idle, walk),
                    "idle",
                    listOf(AnimationTransition("run", "walk")),
                )
            }.message.orEmpty(),
            "source state 'run' does not exist",
        )
    }

    @Test
    fun `state clips are validated against the skeleton`() {
        val badClip = AnimationClip(
            name = "bad",
            durationSeconds = 1f,
            channels = listOf(
                BoneChannel(4, translation = listOf(VectorKey(0f, Vec3.ZERO))),
            ),
        )

        assertContains(
            assertFailsWith<AnimationException> {
                AnimationStateMachine(skeleton, listOf(AnimationState("bad", badClip)), "bad")
            }.message.orEmpty(),
            "references bone index 4",
        )
    }

    @Test
    fun `invalid state values are rejected`() {
        assertFailsWith<AnimationException> { AnimationState(" ", clip) }
        assertFailsWith<AnimationException> { AnimationState("bad", clip, speed = Float.NaN) }
        assertFailsWith<AnimationException> { AnimationState("bad", clip, speed = Float.POSITIVE_INFINITY) }
        assertFailsWith<AnimationException> { AnimationState("bad", clip, speed = -1f) }
        assertFailsWith<AnimationException> { AnimationState("bad", clip, startTimeSeconds = Float.NaN) }
        assertFailsWith<AnimationException> { AnimationState("bad", clip, startTimeSeconds = -1f) }
    }

    @Test
    fun `invalid transition values are rejected`() {
        assertFailsWith<AnimationException> { AnimationTransition(" ", "b") }
        assertFailsWith<AnimationException> { AnimationTransition("a", " ") }
        assertFailsWith<AnimationException> { AnimationTransition("a", "a") }
        assertFailsWith<AnimationException> {
            AnimationTransition("a", "b", durationSeconds = Float.NaN)
        }
        assertFailsWith<AnimationException> {
            AnimationTransition("a", "b", durationSeconds = Float.POSITIVE_INFINITY)
        }
        assertFailsWith<AnimationException> {
            AnimationTransition("a", "b", durationSeconds = -0.1f)
        }
        assertContains(
            assertFailsWith<AnimationException> { AnimationTransition("a", "a") }.message.orEmpty(),
            "two different states",
        )
    }

    @Test
    fun `invalid update deltas are rejected`() {
        val machine = AnimationStateMachine(skeleton, listOf(idle), "idle")

        assertFailsWith<AnimationException> { machine.update(Float.NaN) }
        assertFailsWith<AnimationException> { machine.update(Float.POSITIVE_INFINITY) }
        assertFailsWith<AnimationException> { machine.update(-0.1f) }
    }
}
