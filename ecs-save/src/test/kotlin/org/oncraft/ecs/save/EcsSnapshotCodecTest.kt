package org.oncraft.ecs.save

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.EntityId

class EcsSnapshotCodecTest {

    @Test
    fun `full round trip preserves entities generations components and empty entities`() {
        val codec = referenceCodec()
        val world = EcsWorld()
        val first = world.create()
        val reusedSlot = world.create()
        val empty = world.create()

        world.add(first, positionKey, Position(1.5, 2.5))
        world.add(first, healthKey, Health(7, 10))
        world.add(reusedSlot, tagKey, Tag("temporary"))
        assertTrue(world.destroy(reusedSlot))

        val replacement = world.create()
        assertEquals(EntityId(1, 1), replacement)
        world.add(replacement, inventoryKey, Inventory(listOf("potion", "rope")))
        world.add(replacement, positionKey, Position(9.0, 8.0))

        val json = codec.saveToString(world)
        val loaded = codec.load(json)

        assertEquals(world.entities(), loaded.entities())
        assertEquals(3, loaded.aliveCount)
        assertEquals(world.aliveCount, loaded.aliveCount)
        assertEquals(world.slotCount(), loaded.slotCount())
        assertEquals(world.freeSlots(), loaded.freeSlots())
        assertEquals(listOf(first, replacement, empty), loaded.entities())
        assertFalse(loaded.isAlive(EntityId(1, 0)))
        assertTrue(loaded.isAlive(replacement))
        assertEquals(Position(1.5, 2.5), loaded.get(first, positionKey))
        assertEquals(Health(7, 10), loaded.get(first, healthKey))
        assertEquals(Position(9.0, 8.0), loaded.get(replacement, positionKey))
        assertEquals(Inventory(listOf("potion", "rope")), loaded.get(replacement, inventoryKey))
        assertNull(loaded.get(empty, positionKey))
    }

    @Test
    fun `destroyed free slots keep their generation and create order after load`() {
        val codec = referenceCodec()
        val world = EcsWorld()
        world.create()
        val second = world.create()
        val third = world.create()
        assertTrue(world.destroy(second))
        assertTrue(world.destroy(third))

        assertEquals(listOf(EntityId(1, 1), EntityId(2, 1)), world.freeSlots())
        val loaded = codec.load(codec.saveToString(world))

        assertEquals(listOf(EntityId(1, 1), EntityId(2, 1)), loaded.freeSlots())
        assertEquals(EntityId(1, 1), loaded.create())
        assertEquals(EntityId(2, 1), loaded.create())
        assertEquals(EntityId(3, 0), loaded.create())
    }

    @Test
    fun `save is deterministic and save-load-save is byte identical`() {
        val codec = referenceCodec()
        val world = buildWorld(addOrder = listOf(2, 0, 1))

        val first = codec.saveToString(world)
        val second = codec.saveToString(world)
        assertEquals(first, second)

        val reloaded = codec.load(first)
        assertEquals(first, codec.saveToString(reloaded))
    }

    @Test
    fun `ordering does not depend on component insertion order`() {
        val codec = referenceCodec()
        val first = buildWorld(addOrder = listOf(0, 1, 2))
        val second = buildWorld(addOrder = listOf(2, 1, 0))

        assertEquals(
            codec.saveToString(first),
            codec.saveToString(second),
        )
    }

    @Test
    fun `json field and component key order is canonical`() {
        val json = referenceCodec().saveToString(buildWorld(addOrder = listOf(0, 1, 2)))

        assertTrue(json.startsWith("{\"format\":\"oncraft.ecs\",\"version\":1,"))
        assertTrue(json.indexOf("\"entities\"") < json.indexOf("\"components\""))
        assertTrue(json.indexOf(inventoryKey.name) < json.indexOf(positionKey.name))
        assertTrue(json.indexOf(positionKey.name) < json.indexOf(tagKey.name))
    }

    @Test
    fun `empty world has a stable minimal document`() {
        val codec = referenceCodec()
        val json = codec.saveToString(EcsWorld())

        assertEquals(
            "{\"format\":\"oncraft.ecs\",\"version\":1,\"entities\":[],\"components\":[]}",
            json,
        )
        val loaded = codec.load(json)
        assertEquals(0, loaded.aliveCount)
        assertEquals(0, loaded.slotCount())
        assertTrue(loaded.entities().isEmpty())
        assertTrue(loaded.componentKeys().isEmpty())
    }

    @Test
    fun `free slots are written only when the free set is non-empty`() {
        val codec = referenceCodec()
        val world = EcsWorld()
        val entity = world.create()
        world.add(entity, positionKey, Position(1.0, 1.0))
        assertFalse(codec.saveToString(world).contains("freeSlots"))

        assertTrue(world.destroy(entity))
        assertTrue(codec.saveToString(world).contains("\"freeSlots\""))
    }

    @Test
    fun `unknown components can be skipped with diagnostics`() {
        val world = buildWorld(addOrder = listOf(0, 1, 2))
        val json = referenceCodec().saveToString(world)
        val skipCodec = EcsSnapshotCodec(
            EcsCodecRegistry.of(positionCodec),
            unknownComponentPolicy = UnknownComponentPolicy.SKIP,
        )

        val result = skipCodec.loadWithDiagnostics(json)

        assertEquals(
            listOf(healthKey.name, inventoryKey.name, tagKey.name),
            result.skippedComponentKeys,
        )
        assertEquals(world.entities(), result.world.entities())
        assertEquals(2, result.world.componentCount(positionKey))
        assertEquals(0, result.world.componentCount(tagKey))
    }

    @Test
    fun `loadInto restores an empty target and rejects a used target`() {
        val codec = referenceCodec()
        val source = buildWorld(addOrder = listOf(0, 1, 2))
        val json = codec.saveToString(source)

        val target = EcsWorld()
        assertSame(target, codec.loadInto(target, json))
        assertEquals(source.entities(), target.entities())
        assertEquals(source.aliveCount, target.aliveCount)
        assertEquals(source.slotCount(), target.slotCount())
        assertEquals(Position(1.0, 1.0), target.get(EntityId(0, 0), positionKey))

        assertSnapshotError(EcsSnapshotErrorCode.INVALID_ENTITY) {
            codec.loadInto(target, json)
        }
        val onlyDestroyedSlots = EcsWorld()
        onlyDestroyedSlots.create()
        onlyDestroyedSlots.destroy(EntityId(0, 0))
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_ENTITY) {
            codec.loadInto(onlyDestroyedSlots, json)
        }
    }

    @Test
    fun `pending commands and reservations are not snapshotted`() {
        val codec = referenceCodec()
        val world = EcsWorld()
        val committed = world.create()
        world.add(committed, positionKey, Position(1.0, 1.0))
        val commands = world.commands()
        val reserved = commands.spawn()

        val loaded = codec.load(codec.saveToString(world))

        assertEquals(listOf(committed), loaded.entities())
        assertEquals(1, loaded.aliveCount)
        assertEquals(1, loaded.slotCount())
        assertFalse(loaded.isAlive(reserved))
        assertEquals(EntityId(1, 0), loaded.create())
    }

    @Test
    fun `generic codec supports primitive string and boolean components`() {
        val labelKey = ComponentKey.of<String>()
        val activeKey = ComponentKey.of<Boolean>()
        val countKey = ComponentKey.of<Int>()
        val codec = EcsSnapshotCodec(
            EcsCodecRegistry.of(
                JacksonComponentCodec.of(labelKey),
                JacksonComponentCodec.of(activeKey),
                JacksonComponentCodec.of(countKey),
            ),
        )
        val world = EcsWorld()
        val entity = world.create()
        world.add(entity, labelKey, "hero")
        world.add(entity, activeKey, true)
        world.add(entity, countKey, 42)

        val loaded = codec.load(codec.saveToString(world))

        assertEquals("hero", loaded.get(entity, labelKey))
        assertEquals(true, loaded.get(entity, activeKey))
        assertEquals(42, loaded.get(entity, countKey))
    }

    @Test
    fun `entity id component codec keeps references literal`() {
        val entityRefKey = ComponentKey.of<EntityId>()
        val codec = EcsSnapshotCodec(
            EcsCodecRegistry.of(EntityIdComponentCodec(entityRefKey)),
        )
        val world = EcsWorld()
        val owner = world.create()
        val target = world.create()
        world.create()
        world.add(owner, entityRefKey, target)

        val loaded = codec.load(codec.saveToString(world))

        assertEquals(target, loaded.get(owner, entityRefKey))
        assertEquals(EntityId(1, 0), loaded.get(owner, entityRefKey))
    }

    private fun buildWorld(addOrder: List<Int>): EcsWorld {
        val world = EcsWorld()
        val entities = List(3) { world.create() }
        val additions = listOf<() -> Unit>(
            {
                world.add(entities[0], positionKey, Position(1.0, 1.0))
                world.add(entities[0], healthKey, Health(5, 10))
            },
            { world.add(entities[1], tagKey, Tag("npc")) },
            {
                world.add(entities[2], inventoryKey, Inventory(listOf("rope")))
                world.add(entities[2], positionKey, Position(3.0, 4.0))
            },
        )
        for (index in addOrder) additions[index]()
        return world
    }
}
