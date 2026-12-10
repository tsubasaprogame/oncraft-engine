package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntityLifecycleTest {

    @Test
    fun `create allocates sequential indices and readable ids`() {
        val world = EcsWorld()

        val first = world.create()
        val second = world.create()
        val third = world.create()

        assertEquals(EntityId(0, 0), first)
        assertEquals(EntityId(1, 0), second)
        assertEquals(EntityId(2, 0), third)
        assertEquals("EntityId(0:0)", first.toString())
        assertEquals(3, world.aliveCount)
        assertTrue(world.isAlive(first))
        assertTrue(world.isAlive(second))
        assertTrue(world.isAlive(third))
    }

    @Test
    fun `destroy releases the slot and reuses the lowest free index`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        val third = world.create()

        assertTrue(world.destroy(second))
        assertFalse(world.isAlive(second))
        assertEquals(2, world.aliveCount)

        val reuseMiddle = world.create()
        assertEquals(EntityId(1, 1), reuseMiddle)
        assertTrue(world.isAlive(reuseMiddle))

        assertTrue(world.destroy(first))
        assertTrue(world.destroy(third))
        assertEquals(EntityId(0, 1), world.create())
        assertEquals(EntityId(2, 1), world.create())
    }

    @Test
    fun `stale handle is rejected without touching the new occupant`() {
        val world = EcsWorld()
        val old = world.create()
        assertTrue(world.destroy(old))
        val replacement = world.create()

        assertEquals(EntityId(0, 1), replacement)
        assertFalse(world.isAlive(old))
        assertFalse(world.destroy(old))
        assertTrue(world.isAlive(replacement))
        assertEquals(1, world.aliveCount)

        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.add(old, positionKey, Position(10))
        }
        assertNull(world.get(replacement, positionKey))
    }

    @Test
    fun `destroy clears components before the index is reused`() {
        val world = EcsWorld()
        val first = world.create()
        world.add(first, positionKey, Position(1, 2))
        world.add(first, velocityKey, Velocity(3, 4))

        assertTrue(world.destroy(first))
        val replacement = world.create()

        assertEquals(0, replacement.index)
        assertEquals(1, replacement.generation)
        assertNull(world.get(replacement, positionKey))
        assertNull(world.get(replacement, velocityKey))
        assertEquals(0, world.componentCount(positionKey))
        assertEquals(0, world.componentCount(velocityKey))
    }

    @Test
    fun `invalid entity coordinates are rejected by the value type`() {
        assertFailsWith<IllegalArgumentException> { EntityId(-1, 0) }
        assertFailsWith<IllegalArgumentException> { EntityId(0, -1) }
    }

    @Test
    fun `entities are a sorted detached snapshot`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        val third = world.create()

        val snapshot = world.entities()
        assertEquals(listOf(first, second, third), snapshot)

        assertTrue(world.destroy(second))
        assertEquals(listOf(first, second, third), snapshot)
        assertEquals(listOf(first, third), world.entities())
    }

    @Test
    fun `destroy of an unknown slot is a false no-op`() {
        val world = EcsWorld()
        val entity = world.create()

        assertFalse(world.destroy(EntityId(5, 0)))
        assertFalse(world.destroy(EntityId(entity.index, entity.generation + 1)))
        assertTrue(world.isAlive(entity))
        assertEquals(1, world.aliveCount)
    }
}
