package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EcsCommandsTest {

    @Test
    fun `spawn reserves an id that becomes alive only after flush`() {
        val world = EcsWorld()
        val commands = world.commands()

        val entity = commands.spawn()
        assertEquals(EntityId(0, 0), entity)
        assertFalse(world.isAlive(entity))
        assertEquals(0, world.aliveCount)

        commands.add(entity, positionKey, Position(1, 2))
        assertEquals(2, commands.pendingCount)

        assertEquals(2, world.flush(commands))
        assertTrue(world.isAlive(entity))
        assertEquals(Position(1, 2), world.get(entity, positionKey))
        assertEquals(1, world.aliveCount)
        assertEquals(0, commands.pendingCount)
    }

    @Test
    fun `commands are applied in FIFO order`() {
        val world = EcsWorld()
        val commands = EcsCommands(world)

        val first = commands.spawn()
        commands.add(first, positionKey, Position(1))
        val second = commands.spawn()
        commands.add(second, velocityKey, Velocity(2))
        commands.destroy(first)

        assertEquals(5, commands.apply())

        assertFalse(world.isAlive(first))
        assertTrue(world.isAlive(second))
        assertEquals(Velocity(2), world.get(second, velocityKey))
        assertEquals(1, world.aliveCount)
    }

    @Test
    fun `reserved ids are not reused by direct creation before flush`() {
        val world = EcsWorld()
        val commands = world.commands()

        val reserved = commands.spawn()
        val direct = world.create()

        assertEquals(EntityId(0, 0), reserved)
        assertEquals(EntityId(1, 0), direct)
        assertFalse(world.isAlive(reserved))
        assertTrue(world.isAlive(direct))
        assertEquals(1, world.aliveCount)

        world.flush(commands)
        assertTrue(world.isAlive(reserved))
        assertEquals(2, world.aliveCount)
        assertEquals(listOf(reserved, direct), world.entities())
    }

    @Test
    fun `remove command applies at the boundary`() {
        val world = EcsWorld()
        val entity = world.create()
        world.add(entity, positionKey, Position(1))
        val commands = world.commands()

        commands.remove(entity, positionKey)
        assertEquals(1, world.flush(commands))

        assertFalse(world.has(entity, positionKey))
        assertEquals(0, world.componentCount(positionKey))
    }

    @Test
    fun `duplicate and stale destroys are stable no-ops`() {
        val world = EcsWorld()
        val entity = world.create()
        val commands = world.commands()

        commands.destroy(entity)
        commands.destroy(entity)
        world.flush(commands)
        assertFalse(world.isAlive(entity))

        commands.destroy(entity)
        world.flush(commands)
        assertFalse(world.isAlive(entity))
        assertEquals(0, world.aliveCount)
    }

    @Test
    fun `destroy followed by add fails and keeps remaining commands`() {
        val world = EcsWorld()
        val entity = world.create()
        val commands = world.commands()

        commands.add(entity, positionKey, Position(1))
        commands.destroy(entity)
        commands.add(entity, velocityKey, Velocity(1))

        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.flush(commands)
        }

        assertFalse(world.isAlive(entity))
        assertTrue(world.entities().isEmpty())
        assertEquals(0, world.componentCount(positionKey))
        assertEquals(1, commands.pendingCount)

        commands.clear()
        assertEquals(0, commands.pendingCount)
    }

    @Test
    fun `spawn and destroy in one buffer leaves a reusable slot`() {
        val world = EcsWorld()
        val commands = world.commands()

        val entity = commands.spawn()
        commands.destroy(entity)
        world.flush(commands)

        assertFalse(world.isAlive(entity))
        assertEquals(0, world.aliveCount)

        val replacement = world.create()
        assertEquals(EntityId(0, 1), replacement)
        assertFalse(world.isAlive(entity))
    }

    @Test
    fun `clear releases reservations and invalidates their handles`() {
        val world = EcsWorld()
        val commands = world.commands()

        val entity = commands.spawn()
        assertFalse(world.isAlive(entity))

        commands.clear()
        assertEquals(0, commands.pendingCount)
        assertFalse(world.isAlive(entity))

        val replacement = world.create()
        assertEquals(EntityId(0, 1), replacement)
        assertFalse(world.isAlive(entity))
        assertTrue(world.isAlive(replacement))
    }

    @Test
    fun `foreign command buffer is rejected by flush`() {
        val world = EcsWorld()
        val other = EcsCommands(EcsWorld())

        assertEcsError(EcsErrorCode.INVALID_COMMAND) {
            world.flush(other)
        }
    }

    @Test
    fun `component type is validated when a command is queued`() {
        val world = EcsWorld()
        val entity = world.create()
        val commands = world.commands()

        @Suppress("UNCHECKED_CAST")
        val forged = ComponentKey.of<String>() as ComponentKey<Any>

        assertEcsError(EcsErrorCode.INVALID_COMPONENT) {
            commands.add(entity, forged, 42)
        }
        assertEquals(0, commands.pendingCount)
    }

    @Test
    fun `commands may target an entity created directly`() {
        val world = EcsWorld()
        val entity = world.create()
        val commands = world.commands()

        commands.add(entity, tagKey, Tag("queued"))
        world.flush(commands)
        assertEquals(Tag("queued"), world.get(entity, tagKey))

        commands.destroy(entity)
        world.flush(commands)
        assertFalse(world.isAlive(entity))
        assertTrue(world.query(setOf(tagKey)).isEmpty())
    }
}
