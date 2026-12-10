package org.oncraft.steering

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BlenderAndSystemTest {

    @Test
    fun `blend sums weighted contributions in priority order`() {
        val seek = SteeringContribution("seek", SteeringVec2(1.0, 0.0), weight = 2.0, priority = 0)
        val align = SteeringContribution("align", SteeringVec2(0.0, 1.0), weight = 1.0, priority = 1)

        val expected = SteeringVec2(2.0, 1.0)
        assertEquals(expected, SteeringBlender.blend(listOf(align, seek), maxForce = 10.0))
        assertEquals(expected, SteeringBlender.blend(listOf(seek, align), maxForce = 10.0))
        assertEquals(expected, SteeringPipeline(listOf(align, seek)).blend(10.0))
    }

    @Test
    fun `blend clamps the final force`() {
        val result = SteeringBlender.blend(
            listOf(SteeringContribution("diagonal", SteeringVec2(3.0, 4.0))),
            maxForce = 2.0,
        )
        assertEquals(1.2, result.x, 1e-12)
        assertEquals(1.6, result.y, 1e-12)
    }

    @Test
    fun `blend handles empty and invalid input`() {
        assertEquals(SteeringVec2.ZERO, SteeringBlender.blend(emptyList(), 1.0))
        assertFailsWith<IllegalArgumentException> {
            SteeringBlender.blend(emptyList(), 0.0)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringContribution(" ", SteeringVec2.ZERO)
        }
        assertFailsWith<IllegalArgumentException> {
            SteeringContribution("x", SteeringVec2.ZERO, weight = -1.0)
        }
    }

    @Test
    fun `fixed step integrates force mass and speed clamp`() {
        val system = SteeringSystem(tickSeconds = 0.5)
        val agent = SteeringAgent(
            id = 1L,
            position = SteeringVec2.ZERO,
            velocity = SteeringVec2.ZERO,
            maxSpeed = 1.0,
            maxForce = 10.0,
            mass = 1.0,
        )

        var state = agent
        repeat(10) {
            state = system.step(listOf(state), deltaTicks = 2) { _, _ -> SteeringVec2(100.0, 0.0) }
                .single()
        }

        assertEquals(1.0, state.velocity.x, 1e-12)
        assertEquals(10.0, state.position.x, 1e-12)
        assertEquals(20L, system.tick)
    }

    @Test
    fun `mass scales acceleration`() {
        val system = SteeringSystem(tickSeconds = 1.0)
        val agent = SteeringAgent(
            id = 1L,
            position = SteeringVec2.ZERO,
            maxSpeed = 10.0,
            maxForce = 10.0,
            mass = 2.0,
        )

        val next = system.step(listOf(agent), deltaTicks = 1) { _, _ -> SteeringVec2(2.0, 0.0) }.single()
        assertEquals(1.0, next.velocity.x, 1e-12)
        assertEquals(1.0, next.position.x, 1e-12)
    }

    @Test
    fun `step processes agents by id against one snapshot`() {
        val calls = ArrayList<Long>()
        val seen = ArrayList<List<Long>>()
        val system = SteeringSystem(tickSeconds = 1.0)
        val agents = listOf(
            SteeringAgent(9L, SteeringVec2(1.0, 0.0)),
            SteeringAgent(3L, SteeringVec2.ZERO),
        )

        val next = system.step(agents, deltaTicks = 1) { agent, snapshot ->
            calls.add(agent.id)
            seen.add(snapshot.map { it.id })
            SteeringVec2.ZERO
        }

        assertEquals(listOf(3L, 9L), calls)
        assertEquals(listOf(listOf(3L, 9L), listOf(3L, 9L)), seen)
        assertEquals(listOf(3L, 9L), next.map { it.id })
    }

    @Test
    fun `zero step does not change state or invoke behaviors`() {
        val system = SteeringSystem(tickSeconds = 1.0)
        val agent = SteeringAgent(1L, SteeringVec2(1.0, 2.0), SteeringVec2(3.0, 4.0))
        var calls = 0

        val next = system.step(listOf(agent), deltaTicks = 0) { _, _ ->
            calls += 1
            SteeringVec2.ZERO
        }

        assertEquals(listOf(agent), next)
        assertEquals(0L, system.tick)
        assertEquals(0, calls)
    }

    @Test
    fun `duplicate ids and invalid ticks are rejected`() {
        val system = SteeringSystem(tickSeconds = 1.0)
        val duplicate = listOf(SteeringAgent(1L, SteeringVec2.ZERO), SteeringAgent(1L, SteeringVec2.ZERO))

        assertFailsWith<IllegalArgumentException> {
            system.step(duplicate, 1) { _, _ -> SteeringVec2.ZERO }
        }
        assertFailsWith<IllegalArgumentException> {
            system.step(emptyList(), -1) { _, _ -> SteeringVec2.ZERO }
        }
        assertFailsWith<IllegalArgumentException> { SteeringSystem(0.0) }
    }

    @Test
    fun `repeated fixed-step runs are identical`() {
        fun run(): List<SteeringAgent> {
            val system = SteeringSystem(tickSeconds = 1.0 / 60.0)
            var state = listOf(
                SteeringAgent(2L, SteeringVec2(1.0, 0.0), maxSpeed = 3.0, maxForce = 2.0),
                SteeringAgent(1L, SteeringVec2.ZERO, maxSpeed = 3.0, maxForce = 2.0),
            )
            repeat(240) {
                state = system.step(state, deltaTicks = 1) { agent, snapshot ->
                    Seek.force(agent, SteeringVec2(10.0, 5.0)) +
                        Separation.force(agent, snapshot, SteeringConfig())
                }
            }
            return system.step(state, deltaTicks = 0) { _, _ -> SteeringVec2.ZERO }
        }

        assertEquals(run(), run())
    }

    @Test
    fun `ordered agents fast path keeps the contract for sorted input`() {
        val sorted = listOf(
            SteeringAgent(1L, SteeringVec2.ZERO),
            SteeringAgent(3L, SteeringVec2.ZERO),
        )
        val ordered = SteeringSystem.orderedAgents(sorted)
        assertEquals(sorted, ordered)
        assertTrue(ordered !== sorted, "orderedAgents must return a detached list")

        assertFailsWith<IllegalArgumentException> {
            SteeringSystem.orderedAgents(
                listOf(
                    SteeringAgent(2L, SteeringVec2.ZERO),
                    SteeringAgent(1L, SteeringVec2.ZERO),
                    SteeringAgent(2L, SteeringVec2.ZERO),
                ),
            )
        }
    }

    @Test
    fun `world addAll rejects a partial batch without mutating the world`() {
        val world = SteeringWorld(SteeringSystem(tickSeconds = 1.0))
        world.add(SteeringAgent(1L, SteeringVec2.ZERO))

        assertFailsWith<IllegalArgumentException> {
            world.addAll(
                listOf(
                    SteeringAgent(2L, SteeringVec2.ZERO),
                    SteeringAgent(1L, SteeringVec2.ZERO),
                ),
            )
        }

        assertEquals(listOf(1L), world.agents().map { it.id })
    }

    @Test
    fun `world keeps stable id order and snapshot text`() {
        val world = SteeringWorld(SteeringSystem(tickSeconds = 1.0))
        world.addAll(
            listOf(
                SteeringAgent(5L, SteeringVec2(5.0, 0.0)),
                SteeringAgent(2L, SteeringVec2(2.0, 0.0)),
            ),
        )

        assertEquals(listOf(2L, 5L), world.agents().map { it.id })
        assertFailsWith<IllegalArgumentException> {
            world.add(SteeringAgent(2L, SteeringVec2.ZERO))
        }

        world.step(deltaTicks = 4) { _, _ -> SteeringVec2.ZERO }
        val snapshot = world.snapshot()
        assertEquals(4L, snapshot.tick)
        assertEquals(listOf(2L, 5L), snapshot.agents.map { it.id })

        val text = snapshot.toText()
        assertTrue(text.startsWith("tick=4 agents=2"))
        assertEquals(3, text.lines().size)
        assertEquals(text, world.snapshot().toText())

        assertTrue(world.remove(5L))
        assertTrue(!world.remove(5L))
    }

    @Test
    fun `snapshot rejects unordered agents`() {
        assertFailsWith<IllegalArgumentException> {
            SteeringSnapshot(
                0L,
                listOf(SteeringAgent(2L, SteeringVec2.ZERO), SteeringAgent(1L, SteeringVec2.ZERO)),
            )
        }
    }
}
