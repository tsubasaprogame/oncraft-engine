package org.oncraft.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EcsSnapshotApiTest {

    @Test
    fun `componentKeys are sorted by stable name including drained storages`() {
        val world = EcsWorld()
        val entity = world.create()
        world.add(entity, velocityKey, Velocity(1))
        world.add(entity, positionKey, Position(2))
        world.add(entity, tagKey, Tag("hero"))
        world.remove(entity, velocityKey)

        assertEquals(0, world.componentCount(velocityKey))
        assertEquals(
            listOf(positionKey, tagKey),
            world.componentKeys().filter { world.componentCount(it) > 0 },
        )
        assertEquals(
            listOf(positionKey.name, tagKey.name, velocityKey.name).sorted(),
            world.componentKeys().map { it.name },
        )
    }

    @Test
    fun `forEachComponent walks in entity index order and tolerates mutation`() {
        val world = EcsWorld()
        val entities = List(4) { world.create() }
        world.add(entities[3], positionKey, Position(3))
        world.add(entities[0], positionKey, Position(0))
        world.add(entities[2], positionKey, Position(2))
        world.add(entities[1], velocityKey, Velocity(1))

        val seen = mutableListOf<Pair<EntityId, Position>>()
        world.forEachComponent(positionKey) { entity, value ->
            seen += entity to value
            world.remove(entity, positionKey)
            world.add(entity, tagKey, Tag(entity.index.toString()))
        }

        assertEquals(
            listOf(
                entities[0] to Position(0),
                entities[2] to Position(2),
                entities[3] to Position(3),
            ),
            seen,
        )
        assertEquals(0, world.componentCount(positionKey))
        assertEquals(3, world.componentCount(tagKey))
    }

    @Test
    fun `forEachComponent skips entities destroyed before their turn`() {
        val world = EcsWorld()
        val entities = List(3) { world.create() }
        entities.forEach { world.add(it, positionKey, Position(it.index)) }

        val seen = mutableListOf<EntityId>()
        world.forEachComponent(positionKey) { entity, _ ->
            seen += entity
            if (entity == entities[0]) {
                assertTrue(world.destroy(entities[1]))
            }
        }

        assertEquals(listOf(entities[0], entities[2]), seen)
    }

    @Test
    fun `restoreEntity preserves exact index and generation in a fresh world`() {
        val world = EcsWorld()

        assertTrue(world.restoreEntity(EntityId(2, 7)))
        assertTrue(world.restoreEntity(EntityId(0, 3)))

        assertEquals(listOf(EntityId(0, 3), EntityId(2, 7)), world.entities())
        assertEquals(2, world.aliveCount)
        assertEquals(3, world.slotCount())
        assertTrue(world.isAlive(EntityId(0, 3)))
        assertTrue(world.isAlive(EntityId(2, 7)))
        assertFalse(world.isAlive(EntityId(0, 0)))
        assertFalse(world.isAlive(EntityId(2, 6)))
        assertTrue(world.freeSlots().isEmpty())
    }

    @Test
    fun `restoreEntity rejects alive and reserved conflicts without mutation`() {
        val world = EcsWorld()
        val alive = world.create()
        world.add(alive, positionKey, Position(1))

        assertFalse(world.restoreEntity(alive))
        assertEquals(1, world.aliveCount)
        assertEquals(1, world.slotCount())
        assertEquals(Position(1), world.get(alive, positionKey))

        val commands = world.commands()
        val reserved = commands.spawn()
        assertFalse(world.isAlive(reserved))
        assertFalse(world.restoreEntity(reserved))
        assertEquals(1, world.aliveCount)
        assertEquals(2, world.slotCount())

        commands.clear()
        assertTrue(world.restoreEntity(reserved))
        assertEquals(2, world.aliveCount)
        assertFalse(reserved in world.freeSlots())
    }

    @Test
    fun `restoreFreeSlot preserves reuse generation and create order`() {
        val world = EcsWorld()
        assertTrue(world.restoreFreeSlot(EntityId(1, 4)))
        assertTrue(world.restoreEntity(EntityId(2, 0)))

        assertEquals(listOf(EntityId(1, 4)), world.freeSlots())
        assertEquals(EntityId(1, 4), world.create())
        assertEquals(EntityId(3, 0), world.create())
        assertEquals(3, world.aliveCount)
    }

    @Test
    fun `restored generations keep normal destroy semantics`() {
        val world = EcsWorld()
        assertTrue(world.restoreEntity(EntityId(0, 5)))

        assertTrue(world.destroy(EntityId(0, 5)))
        assertEquals(listOf(EntityId(0, 6)), world.freeSlots())
        assertEquals(EntityId(0, 6), world.create())
        assertEquals(1, world.aliveCount)
    }

    @Test
    fun `max generation slot retires instead of entering the free set`() {
        val world = EcsWorld()
        val almostRetired = EntityId(0, Int.MAX_VALUE - 1)
        assertTrue(world.restoreEntity(almostRetired))

        assertTrue(world.destroy(almostRetired))
        assertTrue(world.freeSlots().isEmpty())
        assertFalse(world.isAlive(EntityId(0, Int.MAX_VALUE)))

        // The retired slot is skipped and allocation continues after it.
        assertEquals(EntityId(1, 0), world.create())
    }

    @Test
    fun `restoreFreeSlot rejects alive and reserved slots`() {
        val world = EcsWorld()
        val alive = world.create()
        assertFalse(world.restoreFreeSlot(alive))
        assertEquals(1, world.aliveCount)

        val commands = world.commands()
        val reserved = commands.spawn()
        assertFalse(world.restoreFreeSlot(reserved))
        assertTrue(world.freeSlots().isEmpty())
    }

    @Test
    fun `slotCount and freeSlots describe the current allocation table`() {
        val world = EcsWorld()
        val first = world.create()
        val second = world.create()
        val third = world.create()
        assertTrue(world.destroy(second))

        assertEquals(3, world.slotCount())
        assertEquals(listOf(EntityId(1, 1)), world.freeSlots())
        assertEquals(listOf(first, third), world.entities())

        assertTrue(world.restoreFreeSlot(EntityId(1, 9)))
        assertEquals(listOf(EntityId(1, 9)), world.freeSlots())
        assertEquals(EntityId(1, 9), world.create())
    }
}
