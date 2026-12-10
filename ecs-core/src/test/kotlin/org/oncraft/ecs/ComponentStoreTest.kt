package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComponentStoreTest {

    @Test
    fun `add get replace has remove and count`() {
        val world = EcsWorld()
        val entity = world.create()

        assertFalse(world.has(entity, positionKey))
        assertEquals(0, world.componentCount(positionKey))

        world.add(entity, positionKey, Position(1, 2))
        assertEquals(Position(1, 2), world.get(entity, positionKey))
        assertEquals(Position(1, 2), world.require(entity, positionKey))
        assertTrue(world.has(entity, positionKey))
        assertEquals(1, world.componentCount(positionKey))

        world.add(entity, positionKey, Position(9, 9))
        assertEquals(Position(9, 9), world.get(entity, positionKey))
        assertEquals(1, world.componentCount(positionKey))

        assertEquals(Position(9, 9), world.remove(entity, positionKey))
        assertFalse(world.has(entity, positionKey))
        assertNull(world.get(entity, positionKey))
        assertNull(world.remove(entity, positionKey))
        assertEquals(0, world.componentCount(positionKey))
    }

    @Test
    fun `require reports a stable missing component code`() {
        val world = EcsWorld()
        val entity = world.create()

        assertEcsError(EcsErrorCode.MISSING_COMPONENT) {
            world.require(entity, velocityKey)
        }
    }

    @Test
    fun `component counts are tracked per key`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()

        world.add(first, positionKey, Position(1))
        world.add(second, positionKey, Position(2))
        world.add(first, velocityKey, Velocity(3))
        world.add(first, healthKey, Health(4))

        assertEquals(2, world.componentCount(positionKey))
        assertEquals(1, world.componentCount(velocityKey))
        assertEquals(1, world.componentCount(healthKey))
        assertEquals(0, world.componentCount(tagKey))

        world.remove(first, positionKey)
        assertEquals(1, world.componentCount(positionKey))
    }

    @Test
    fun `named keys separate components of the same type`() {
        val world = EcsWorld()
        val entity = world.create()
        val uiPosition = ComponentKey.named<Position>("ui")
        val worldPosition = ComponentKey.of<Position>()

        world.add(entity, worldPosition, Position(1))
        world.add(entity, uiPosition, Position(2))

        assertEquals(Position(1), world.get(entity, worldPosition))
        assertEquals(Position(2), world.get(entity, uiPosition))
        assertEquals(1, world.componentCount(worldPosition))
        assertEquals(1, world.componentCount(uiPosition))
        assertEquals("org.oncraft.ecs.Position#ui", uiPosition.name)
    }

    @Test
    fun `keys are values with stable equality and names`() {
        val first = ComponentKey.of<Position>()
        val second = ComponentKey.of(Position::class)
        val namedFirst = ComponentKey.named<Position>("spawn")
        val namedSecond = ComponentKey.named<Position>("spawn")
        val other = ComponentKey.named<Position>("ui")

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(namedFirst, namedSecond)
        assertEquals(namedFirst.hashCode(), namedSecond.hashCode())
        assertFalse(namedFirst == other)
        assertEquals("org.oncraft.ecs.Position", first.name)
        assertEquals(first.name, first.toString())
    }

    @Test
    fun `blank component key qualifier is rejected`() {
        assertEcsError(EcsErrorCode.INVALID_COMPONENT) {
            ComponentKey.named<Position>("   ")
        }
    }

    @Test
    fun `operations on dead entities fail with the dead entity code`() {
        val world = EcsWorld()
        val entity = world.create()
        world.add(entity, positionKey, Position(1))
        assertTrue(world.destroy(entity))

        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.add(entity, positionKey, Position(2))
        }
        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.get(entity, positionKey)
        }
        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.require(entity, positionKey)
        }
        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.has(entity, positionKey)
        }
        assertEcsError(EcsErrorCode.DEAD_ENTITY) {
            world.remove(entity, positionKey)
        }
    }

    @Test
    fun `runtime component type must match the key`() {
        val world = EcsWorld()
        val entity = world.create()

        @Suppress("UNCHECKED_CAST")
        val forged = ComponentKey.of<String>() as ComponentKey<Any>

        assertEcsError(EcsErrorCode.INVALID_COMPONENT) {
            world.add(entity, forged, 42)
        }
        assertEquals(0, world.componentCount(forged))
    }
}
