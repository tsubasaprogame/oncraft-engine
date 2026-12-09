package org.oncraft.animation

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimationStateMachineTest {

    private val skeleton = Skeleton(listOf(Bone("root")))

    private val idle = AnimationState("idle", constantClip("idle", 0f))
    private val walk = AnimationState("walk", constantClip("walk", 10f))
    private val run = AnimationState("run", constantClip("run", 20f))

    @Test
    fun `unconditional transition starts a crossfade on the next update`() {
        val machine = machine(listOf(AnimationTransition("idle", "walk", durationSeconds = 1f)))

        machine.update(0f)

        assertEquals("idle", machine.currentState.name)
        assertEquals("walk", machine.nextState?.name)
        assertEquals(0f, machine.crossfadeWeight)
        assertVecEquals(Vec3.ZERO, machine.evaluate().localTransform(0).translation, label = "start pose")

        machine.update(1f)

        assertEquals("walk", machine.currentState.name)
        assertNull(machine.nextState)
        assertFalse(machine.isTransitioning)
        assertVecEquals(Vec3(10f, 0f, 0f), machine.evaluate().localTransform(0).translation, label = "end pose")
    }

    @Test
    fun `numeric condition gates the transition`() {
        val machine = machine(
            listOf(
                AnimationTransition(
                    from = "idle",
                    to = "walk",
                    conditions = listOf(
                        AnimationCondition.Numeric("speed", NumericComparison.GREATER, 0.5f),
                    ),
                    durationSeconds = 0.5f,
                ),
            ),
        )

        machine.update(0f)
        assertNull(machine.nextState)

        machine.setParameter("speed", 0.5f)
        machine.update(0f)
        assertNull(machine.nextState, "equal value must not satisfy GREATER")

        machine.setParameter("speed", 0.75f)
        machine.update(0f)
        assertEquals("walk", machine.nextState?.name)
    }

    @Test
    fun `missing parameters never throw and never satisfy a condition`() {
        val machine = machine(
            listOf(
                AnimationTransition(
                    from = "idle",
                    to = "walk",
                    conditions = listOf(
                        AnimationCondition.BoolEquals("absent", true),
                        AnimationCondition.StringEquals("alsoAbsent", "run"),
                        AnimationCondition.Numeric("otherAbsent", NumericComparison.EQUALS, 1f),
                    ),
                ),
            ),
        )

        machine.update(0.5f)

        assertEquals("idle", machine.currentState.name)
        assertNull(machine.nextState)
        assertEquals(0.5f, machine.currentTimeSeconds)
    }

    @Test
    fun `string parameters gate transitions through the machine setter`() {
        val machine = machine(
            listOf(
                AnimationTransition(
                    from = "idle",
                    to = "walk",
                    conditions = listOf(AnimationCondition.StringEquals("stance", "run")),
                    durationSeconds = 0.5f,
                ),
            ),
        )

        machine.update(0f)
        assertNull(machine.nextState)

        machine.setParameter("stance", "run")
        machine.update(0f)
        assertEquals("walk", machine.nextState?.name)
    }

    @Test
    fun `all conditions of a transition are ANDed`() {
        val transition = AnimationTransition(
            from = "idle",
            to = "walk",
            conditions = listOf(
                AnimationCondition.Numeric("speed", NumericComparison.GREATER, 0f),
                AnimationCondition.BoolEquals("grounded", true),
            ),
            durationSeconds = 0.5f,
        )

        fun triggered(speed: Float, grounded: Boolean): Boolean {
            val machine = machine(listOf(transition))
            machine.setParameter("speed", speed)
            machine.setParameter("grounded", grounded)
            machine.update(0f)
            return machine.nextState != null
        }

        assertFalse(triggered(speed = 1f, grounded = false))
        assertFalse(triggered(speed = 0f, grounded = true))
        assertTrue(triggered(speed = 1f, grounded = true))
    }

    @Test
    fun `crossfade samples zero half and completion exactly`() {
        val machine = machine(listOf(AnimationTransition("idle", "walk", durationSeconds = 1f)))

        machine.update(0f)
        assertEquals(0f, machine.crossfadeWeight)
        assertEquals(0f, machine.nextTimeSeconds)
        assertVecEquals(Vec3.ZERO, machine.evaluate().localTransform(0).translation, label = "weight 0")

        machine.update(0.5f)
        assertEquals(0.5f, machine.crossfadeWeight)
        assertEquals(0.5f, machine.nextTimeSeconds)
        assertVecEquals(Vec3(5f, 0f, 0f), machine.evaluate().localTransform(0).translation, label = "weight 0.5")
        assertEquals(Vec3(5f, 0f, 0f), machine.evaluateLocal().single().translation)

        machine.update(0.5f)
        assertEquals("walk", machine.currentState.name)
        assertNull(machine.nextState)
        assertNull(machine.nextTimeSeconds)
        assertEquals(0f, machine.crossfadeWeight)
        assertVecEquals(
            Vec3(10f, 0f, 0f),
            machine.evaluate().localTransform(0).translation,
            label = "completion",
        )
    }

    @Test
    fun `zero duration transition switches instantly and keeps the update delta`() {
        val slide = AnimationState("slide", slidingClip("slide"))
        val machine = machine(
            states = listOf(idle, slide),
            transitions = listOf(AnimationTransition("idle", "slide", durationSeconds = 0f)),
        )

        machine.update(0.25f)

        assertEquals("slide", machine.currentState.name)
        assertNull(machine.nextState)
        assertFalse(machine.isTransitioning)
        assertEquals(0f, machine.crossfadeWeight)
        assertEquals(0.25f, machine.currentTimeSeconds)
        assertVecEquals(Vec3(2.5f, 0f, 0f), machine.evaluate().localTransform(0).translation)
    }

    @Test
    fun `looping states wrap local time`() {
        val slide = AnimationState("slide", slidingClip("slide"))
        val machine = machine(states = listOf(slide), initial = "slide")

        machine.update(0.5f)
        assertEquals(0.5f, machine.currentTimeSeconds)
        assertVecEquals(Vec3(5f, 0f, 0f), machine.evaluate().localTransform(0).translation)

        machine.update(1.75f)
        assertEquals(0.25f, machine.currentTimeSeconds)
        assertVecEquals(Vec3(2.5f, 0f, 0f), machine.evaluate().localTransform(0).translation)
    }

    @Test
    fun `state speed and start time are applied`() {
        val fast = AnimationState("fast", slidingClip("fast"), speed = 2f)
        val fastMachine = machine(states = listOf(fast), initial = "fast")
        fastMachine.update(0.25f)
        assertEquals(0.5f, fastMachine.currentTimeSeconds)
        assertVecEquals(Vec3(5f, 0f, 0f), fastMachine.evaluate().localTransform(0).translation)

        val offset = AnimationState("offset", slidingClip("offset"), startTimeSeconds = 1.5f)
        val offsetMachine = machine(states = listOf(offset), initial = "offset")
        assertEquals(1.5f, offsetMachine.currentTimeSeconds)
        assertVecEquals(Vec3(15f, 0f, 0f), offsetMachine.evaluate().localTransform(0).translation)
    }

    @Test
    fun `non-looping states clamp at the end`() {
        val once = AnimationState("once", slidingClip("once"), loop = false)
        val machine = machine(states = listOf(once), initial = "once")

        machine.update(5f)
        assertEquals(2f, machine.currentTimeSeconds)
        assertVecEquals(Vec3(20f, 0f, 0f), machine.evaluate().localTransform(0).translation)

        machine.update(1f)
        assertEquals(2f, machine.currentTimeSeconds)
        assertVecEquals(Vec3(20f, 0f, 0f), machine.evaluate().localTransform(0).translation)
    }

    @Test
    fun `priority wins and equal priorities keep input order`() {
        val priorityMachine = machine(
            states = listOf(idle, walk, run),
            transitions = listOf(
                AnimationTransition("idle", "walk", durationSeconds = 0f, priority = 1),
                AnimationTransition("idle", "run", durationSeconds = 0f, priority = 5),
            ),
        )
        priorityMachine.update(0f)
        assertEquals("run", priorityMachine.currentState.name)

        val orderMachine = machine(
            states = listOf(idle, walk, run),
            transitions = listOf(
                AnimationTransition("idle", "walk", durationSeconds = 0f, priority = 2),
                AnimationTransition("idle", "run", durationSeconds = 0f, priority = 2),
            ),
        )
        orderMachine.update(0f)
        assertEquals("walk", orderMachine.currentState.name)

        val gatedMachine = machine(
            states = listOf(idle, walk, run),
            transitions = listOf(
                AnimationTransition("idle", "walk", durationSeconds = 0f, priority = 1),
                AnimationTransition(
                    "idle",
                    "run",
                    conditions = listOf(AnimationCondition.BoolEquals("grounded", false)),
                    durationSeconds = 0f,
                    priority = 9,
                ),
            ),
        )
        gatedMachine.update(0f)
        assertEquals("walk", gatedMachine.currentState.name)
    }

    @Test
    fun `transitions are evaluated after a crossfade completes`() {
        val machine = machine(
            states = listOf(idle, walk, run),
            transitions = listOf(
                AnimationTransition("idle", "walk", durationSeconds = 1f),
                AnimationTransition("walk", "run", durationSeconds = 0f),
            ),
        )

        machine.update(0f)
        assertEquals("walk", machine.nextState?.name)
        assertEquals("idle", machine.currentState.name)

        machine.update(0.25f)
        assertEquals("walk", machine.nextState?.name)
        assertEquals("idle", machine.currentState.name)
        assertEquals(0.25f, machine.crossfadeWeight)

        machine.update(0.75f)
        assertEquals("walk", machine.currentState.name)
        assertNull(machine.nextState)

        machine.update(0f)
        assertEquals("run", machine.currentState.name)
    }

    @Test
    fun `reset restores the initial state and keeps parameter values`() {
        val parameters = defaultParameters()
        parameters.setFloat("speed", 1f)
        val machine = AnimationStateMachine(
            skeleton = skeleton,
            states = listOf(idle, walk),
            initialState = "idle",
            transitions = listOf(AnimationTransition("idle", "walk", durationSeconds = 1f)),
            parameters = parameters,
        )

        machine.update(0f)
        machine.update(0.25f)
        assertTrue(machine.isTransitioning)
        assertEquals(0.25f, machine.crossfadeWeight)

        machine.reset()

        assertEquals("idle", machine.currentState.name)
        assertNull(machine.nextState)
        assertFalse(machine.isTransitioning)
        assertEquals(0f, machine.crossfadeWeight)
        assertEquals(0f, machine.currentTimeSeconds)
        assertEquals(1f, machine.parameters.getFloat("speed"))

        machine.update(0f)
        assertTrue(machine.isTransitioning)
    }

    @Test
    fun `same inputs produce bit-identical state and poses`() {
        val transitions = listOf(
            AnimationTransition(
                from = "idle",
                to = "walk",
                conditions = listOf(AnimationCondition.Numeric("speed", NumericComparison.GREATER, 0f)),
                durationSeconds = 0.7f,
            ),
        )
        val first = machine(transitions)
        val second = machine(transitions)

        repeat(120) { index ->
            val delta = 0.01f + (index % 5) * 0.003f
            first.update(delta)
            second.update(delta)
            if (index == 10) {
                first.setParameter("speed", 1f)
                second.setParameter("speed", 1f)
            }

            assertEquals(first.currentState.name, second.currentState.name)
            assertEquals(first.nextState?.name, second.nextState?.name)
            assertEquals(first.currentTimeSeconds, second.currentTimeSeconds)
            assertEquals(first.crossfadeWeight, second.crossfadeWeight)
            assertEquals(first.evaluateLocal(), second.evaluateLocal())
            assertEquals(first.evaluate(), second.evaluate())
        }

        assertEquals(first.evaluate(), first.evaluate())
    }

    private fun constantClip(name: String, x: Float): AnimationClip = AnimationClip(
        name = name,
        durationSeconds = 1f,
        channels = listOf(
            BoneChannel(
                boneIndex = 0,
                translation = listOf(VectorKey(0f, Vec3(x, 0f, 0f))),
            ),
        ),
    )

    private fun slidingClip(
        name: String,
        duration: Float = 2f,
        distance: Float = 20f,
    ): AnimationClip = AnimationClip(
        name = name,
        durationSeconds = duration,
        channels = listOf(
            BoneChannel(
                boneIndex = 0,
                translation = listOf(
                    VectorKey(0f, Vec3.ZERO),
                    VectorKey(duration, Vec3(distance, 0f, 0f)),
                ),
            ),
        ),
    )

    private fun defaultParameters(): AnimationParameterSet = AnimationParameterSet(
        listOf(
            AnimationParameter.float("speed", 0f),
            AnimationParameter.bool("grounded", true),
            AnimationParameter.string("stance", "idle"),
        ),
    )

    private fun machine(
        transitions: List<AnimationTransition> = emptyList(),
        states: List<AnimationState> = listOf(idle, walk),
        initial: String = "idle",
        parameters: AnimationParameterSet = defaultParameters(),
    ): AnimationStateMachine = AnimationStateMachine(
        skeleton = skeleton,
        states = states,
        initialState = initial,
        transitions = transitions,
        parameters = parameters,
    )
}
