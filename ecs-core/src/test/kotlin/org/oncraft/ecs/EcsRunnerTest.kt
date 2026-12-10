package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EcsRunnerTest {

    @Test
    fun `systems run in registration order and receive the tick`() {
        val world = EcsWorld()
        val schedule = EcsSchedule()
        val order = mutableListOf<String>()
        var firstTick = -1L
        var secondTick = -1L

        schedule.add("first") { frame ->
            order += "first"
            firstTick = frame.tick
        }
        schedule.add("second") { frame ->
            order += "second"
            secondTick = frame.tick
        }

        val runner = EcsRunner(world, schedule)
        val result = runner.step(7)

        assertEquals(listOf("first", "second"), order)
        assertEquals(7L, firstTick)
        assertEquals(7L, secondTick)
        assertEquals(EcsStepResult(tick = 7, systemsRun = 2, appliedCommands = 0), result)
        assertEquals(0, runner.commands.pendingCount)
    }

    @Test
    fun `commands are applied once after every system for the tick`() {
        val world = EcsWorld()
        val schedule = EcsSchedule()
        var reserved: EntityId? = null
        var aliveDuringSecondSystem = true

        schedule.add("spawner") { frame ->
            reserved = frame.commands.spawn()
        }
        schedule.add("observer") { frame ->
            aliveDuringSecondSystem = frame.world.isAlive(reserved!!)
        }

        val runner = EcsRunner(world, schedule)
        val result = runner.step(3)

        assertEquals(false, aliveDuringSecondSystem)
        assertTrue(world.isAlive(reserved!!))
        assertEquals(1, result.appliedCommands)
        assertEquals(1, world.aliveCount)
    }

    @Test
    fun `commands from different systems share one FIFO boundary`() {
        val world = EcsWorld()
        val schedule = EcsSchedule()
        var spawned: EntityId? = null

        schedule.add("spawner") { frame ->
            spawned = frame.commands.spawn()
        }
        schedule.add("decorator") { frame ->
            frame.commands.add(spawned!!, tagKey, Tag("after-spawn"))
        }

        val runner = EcsRunner(world, schedule)
        val result = runner.step(1)

        assertEquals(2, result.appliedCommands)
        assertTrue(world.isAlive(spawned!!))
        assertEquals(Tag("after-spawn"), world.get(spawned!!, tagKey))
    }

    @Test
    fun `repeated identical runs are deterministic`() {
        assertEquals(scenario(), scenario())
    }

    @Test
    fun `schedule rejects duplicate and blank system ids`() {
        val schedule = EcsSchedule()
        schedule.add("worker") { }

        assertEcsError(EcsErrorCode.INVALID_SYSTEM) {
            schedule.add("") { }
        }
        assertEcsError(EcsErrorCode.DUPLICATE_SYSTEM) {
            schedule.add("worker") { }
        }
        assertEquals(listOf("worker"), schedule.systems().map { it.id })
    }

    @Test
    fun `schedule freezes after the first step`() {
        val schedule = EcsSchedule()
        schedule.add("worker") { }
        val runner = EcsRunner(EcsWorld(), schedule)

        runner.step(0)
        assertTrue(schedule.isFrozen)
        assertEcsError(EcsErrorCode.INVALID_SYSTEM) {
            schedule.add("late") { }
        }
    }

    @Test
    fun `a throwing system skips the rest and does not flush commands`() {
        val world = EcsWorld()
        val schedule = EcsSchedule()
        val seenTicks = mutableListOf<Long>()

        schedule.add("boom") { frame ->
            frame.commands.spawn()
            error("boom")
        }
        schedule.add("never") { frame ->
            seenTicks += frame.tick
        }

        val runner = EcsRunner(world, schedule)
        val error = assertFailsWith<IllegalStateException> {
            runner.step(1)
        }

        assertEquals("boom", error.message)
        assertTrue(seenTicks.isEmpty())
        assertEquals(1, runner.commands.pendingCount)
        assertTrue(world.entities().isEmpty())
        assertEquals(0, world.aliveCount)

        runner.commands.clear()
        assertEquals(0, runner.commands.pendingCount)
    }

    @Test
    fun `runner rejects a command buffer from another world`() {
        assertEcsError(EcsErrorCode.INVALID_COMMAND) {
            EcsRunner(
                world = EcsWorld(),
                schedule = EcsSchedule(),
                commands = EcsCommands(EcsWorld()),
            )
        }
    }

    private fun scenario(): String {
        val world = EcsWorld()
        val schedule = EcsSchedule()

        repeat(3) { index ->
            val entity = world.create()
            world.add(entity, positionKey, Position(index, 0))
            world.add(entity, velocityKey, Velocity(1, 0))
        }

        schedule.add("movement") { frame ->
            frame.world.forEach(setOf(positionKey, velocityKey)) { entity ->
                val position = frame.world.require(entity, positionKey)
                val velocity = frame.world.require(entity, velocityKey)
                frame.world.add(
                    entity,
                    positionKey,
                    Position(position.x + velocity.dx, position.y + velocity.dy),
                )
            }
        }

        val runner = EcsRunner(world, schedule)
        runner.step(10)
        runner.step(11)

        val positions = world.entities().joinToString { entity ->
            val position = world.require(entity, positionKey)
            "${entity.index}:${position.x},${position.y}"
        }
        return runner.stats().toText() + "\n" + positions
    }
}
