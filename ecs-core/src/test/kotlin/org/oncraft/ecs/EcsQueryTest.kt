package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EcsQueryTest {

    @Test
    fun `query filters by include and exclude in entity index order`() {
        val world = EcsWorld()
        val entities = List(5) { world.create() }

        world.add(entities[0], positionKey, Position(0))
        world.add(entities[1], positionKey, Position(1))
        world.add(entities[1], velocityKey, Velocity(1))
        world.add(entities[2], velocityKey, Velocity(2))
        world.add(entities[3], positionKey, Position(3))
        world.add(entities[3], velocityKey, Velocity(3))
        world.add(entities[3], healthKey, Health(10))
        world.add(entities[4], positionKey, Position(4))

        assertEquals(
            listOf(entities[0], entities[1], entities[3], entities[4]),
            world.query(setOf(positionKey)),
        )
        assertEquals(
            listOf(entities[0], entities[4]),
            world.query(setOf(positionKey), setOf(velocityKey)),
        )
        assertEquals(
            listOf(entities[1], entities[3]),
            world.query(setOf(positionKey, velocityKey)),
        )
        assertEquals(
            listOf(entities[1]),
            world.query(setOf(positionKey, velocityKey), setOf(healthKey)),
        )
        assertTrue(world.query(setOf(positionKey), setOf(positionKey)).isEmpty())
        assertTrue(world.query(setOf(tagKey)).isEmpty())
        assertTrue(world.query(setOf(positionKey, tagKey)).isEmpty())
    }

    @Test
    fun `query result does not depend on include set iteration order`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        world.add(first, positionKey, Position(1))
        world.add(first, velocityKey, Velocity(1))
        world.add(second, velocityKey, Velocity(2))

        val forward = linkedSetOf(positionKey, velocityKey)
        val reverse = linkedSetOf(velocityKey, positionKey)

        assertEquals(world.query(forward), world.query(reverse))
        assertEquals(listOf(first), world.query(forward))
    }

    @Test
    fun `query is a detached snapshot`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        val third = world.create()
        world.add(first, positionKey, Position(1))
        world.add(second, positionKey, Position(2))
        world.add(third, positionKey, Position(3))

        val snapshot = world.query(setOf(positionKey))
        assertEquals(listOf(first, second, third), snapshot)

        assertTrue(world.destroy(first))
        assertEquals(3, snapshot.size)
        assertEquals(listOf(second, third), world.query(setOf(positionKey)))
    }

    @Test
    fun `query orders by index including reused slots`() {
        val world = EcsWorld()
        val first = world.create()
        val middle = world.create()
        val last = world.create()
        world.add(first, positionKey, Position(0))
        world.add(middle, positionKey, Position(1))
        world.add(last, positionKey, Position(2))

        assertTrue(world.destroy(middle))
        val replacement = world.create()
        world.add(replacement, positionKey, Position(3))

        assertEquals(
            listOf(first, replacement, last),
            world.query(setOf(positionKey)),
        )
    }

    @Test
    fun `empty include is rejected with a stable query code`() {
        val world = EcsWorld()
        world.create()

        assertEcsError(EcsErrorCode.INVALID_QUERY) {
            world.query(emptySet())
        }
        assertEcsError(EcsErrorCode.INVALID_QUERY) {
            world.forEach(emptySet()) { }
        }
    }

    @Test
    fun `forEach uses a snapshot and tolerates component removal`() {
        val world = EcsWorld()
        val entities = List(3) { world.create() }
        entities.forEach { world.add(it, positionKey, Position(it.index)) }

        val seen = mutableListOf<EntityId>()
        world.forEach(setOf(positionKey)) { entity ->
            seen += entity
            world.add(entity, velocityKey, Velocity(entity.index))
            world.remove(entity, positionKey)
        }

        assertEquals(entities, seen)
        assertEquals(3, world.componentCount(velocityKey))
        assertTrue(world.query(setOf(positionKey)).isEmpty())
        assertEquals(0, world.componentCount(positionKey))
    }

    @Test
    fun `forEach skips entities destroyed before their turn`() {
        val world = EcsWorld()
        val entities = List(3) { world.create() }
        entities.forEach { world.add(it, positionKey, Position(it.index)) }

        val seen = mutableListOf<EntityId>()
        world.forEach(setOf(positionKey)) { entity ->
            seen += entity
            if (entity == entities[0]) {
                assertTrue(world.destroy(entities[1]))
            }
        }

        assertEquals(listOf(entities[0], entities[2]), seen)
    }

    @Test
    fun `forEach respects exclude`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        world.add(first, positionKey, Position(1))
        world.add(second, positionKey, Position(2))
        world.add(second, velocityKey, Velocity(1))

        val seen = mutableListOf<EntityId>()
        world.forEach(setOf(positionKey), setOf(velocityKey)) { seen += it }

        assertEquals(listOf(first), seen)
    }
}
