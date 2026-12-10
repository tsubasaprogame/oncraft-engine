package org.oncraft.ecs.save

import com.fasterxml.jackson.databind.JsonNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.EntityId

class EcsSnapshotErrorsTest {

    private val codec = referenceCodec()

    @Test
    fun `malformed and non-object JSON use INVALID_JSON`() {
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_JSON) { codec.load("") }
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_JSON) { codec.load("   ") }
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_JSON) { codec.load("{") }
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_JSON) { codec.load("[]") }
    }

    @Test
    fun `root format and version are validated`() {
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_FORMAT) {
            codec.load("""{"format":"other.ecs","version":1,"entities":[],"components":[]}""")
        }
        assertSnapshotError(EcsSnapshotErrorCode.UNSUPPORTED_VERSION) {
            codec.load("""{"format":"oncraft.ecs","version":2,"entities":[],"components":[]}""")
        }
        assertSnapshotError(EcsSnapshotErrorCode.UNSUPPORTED_VERSION) {
            codec.load("""{"format":"oncraft.ecs","version":"1","entities":[],"components":[]}""")
        }
        assertSnapshotError(EcsSnapshotErrorCode.UNSUPPORTED_VERSION) {
            codec.load("""{"format":"oncraft.ecs","entities":[],"components":[]}""")
        }
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_FIELD) {
            codec.load("""{"format":"oncraft.ecs","version":1}""")
        }
    }

    @Test
    fun `world component without a codec fails before output`() {
        val world = EcsWorld()
        val entity = world.create()
        world.add(entity, velocityKey, Velocity(1.0, 2.0))

        assertSnapshotError(EcsSnapshotErrorCode.MISSING_CODEC) {
            codec.saveToString(world)
        }
    }

    @Test
    fun `unknown snapshot component fails by default`() {
        val world = EcsWorld()
        world.add(world.create(), positionKey, Position(1.0, 2.0))
        val json = codec.saveToString(world)
        val withoutPosition = EcsSnapshotCodec(EcsCodecRegistry.of(healthCodec))

        assertSnapshotError(EcsSnapshotErrorCode.UNKNOWN_COMPONENT) {
            withoutPosition.load(json)
        }
    }

    @Test
    fun `duplicate and out-of-order entities are rejected`() {
        assertSnapshotError(EcsSnapshotErrorCode.DUPLICATE_ENTITY) {
            codec.load(document(entities = listOf(EntityId(0, 0), EntityId(0, 1))))
        }
        assertSnapshotError(EcsSnapshotErrorCode.OUT_OF_ORDER) {
            codec.load(document(entities = listOf(EntityId(1, 0), EntityId(0, 0))))
        }
    }

    @Test
    fun `duplicate and out-of-order components are rejected`() {
        val duplicate = document(
            components = listOf(
                componentJson(positionKey.name, emptyList()),
                componentJson(positionKey.name, emptyList()),
            ),
        )
        assertSnapshotError(EcsSnapshotErrorCode.DUPLICATE_COMPONENT) { codec.load(duplicate) }

        val outOfOrder = document(
            components = listOf(
                componentJson(tagKey.name, emptyList()),
                componentJson(positionKey.name, emptyList()),
            ),
        )
        assertSnapshotError(EcsSnapshotErrorCode.OUT_OF_ORDER) { codec.load(outOfOrder) }
    }

    @Test
    fun `duplicate entry for one component entity is rejected`() {
        val entry = entryJson(0, 0, """{"x":1.0,"y":2.0}""")
        val json = document(
            entities = listOf(EntityId(0, 0)),
            components = listOf(componentJson(positionKey.name, listOf(entry, entry))),
        )

        assertSnapshotError(EcsSnapshotErrorCode.DUPLICATE_COMPONENT) { codec.load(json) }
    }

    @Test
    fun `component entries must reference alive snapshot entities exactly`() {
        val missing = document(
            entities = listOf(EntityId(0, 0)),
            components = listOf(
                componentJson(
                    positionKey.name,
                    listOf(entryJson(1, 0, """{"x":1.0,"y":2.0}""")),
                ),
            ),
        )
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_ENTITY) { codec.load(missing) }

        val wrongGeneration = document(
            entities = listOf(EntityId(0, 0)),
            components = listOf(
                componentJson(
                    positionKey.name,
                    listOf(entryJson(0, 1, """{"x":1.0,"y":2.0}""")),
                ),
            ),
        )
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_ENTITY) { codec.load(wrongGeneration) }
    }

    @Test
    fun `free slot conflicts and retired generations are rejected`() {
        val duplicateWithEntity = document(
            entities = listOf(EntityId(0, 0)),
            freeSlots = listOf(EntityId(0, 1)),
        )
        assertSnapshotError(EcsSnapshotErrorCode.DUPLICATE_ENTITY) {
            codec.load(duplicateWithEntity)
        }

        val retired = document(freeSlots = listOf(EntityId(0, Int.MAX_VALUE)))
        assertSnapshotError(EcsSnapshotErrorCode.INVALID_ENTITY) { codec.load(retired) }
    }

    @Test
    fun `codec encode and decode failures use CODEC_FAILED`() {
        val encodeFailure = object : ComponentCodec<Position> {
            override val key: ComponentKey<Position> = positionKey
            override fun encode(value: Position): JsonNode = throw IllegalStateException("encode boom")
            override fun decode(node: JsonNode): Position = Position(0.0, 0.0)
        }
        val source = EcsWorld()
        source.add(source.create(), positionKey, Position(1.0, 2.0))
        assertSnapshotError(EcsSnapshotErrorCode.CODEC_FAILED) {
            EcsSnapshotCodec(EcsCodecRegistry.of(encodeFailure)).saveToString(source)
        }

        val decodeFailure = object : ComponentCodec<Position> {
            override val key: ComponentKey<Position> = positionKey
            override fun encode(value: Position): JsonNode =
                EcsSnapshotJson.mapper.valueToTree(value)

            override fun decode(node: JsonNode): Position =
                throw IllegalStateException("decode boom")
        }
        assertSnapshotError(EcsSnapshotErrorCode.CODEC_FAILED) {
            EcsSnapshotCodec(EcsCodecRegistry.of(decodeFailure)).load(codec.saveToString(source))
        }
    }

    @Test
    fun `codecs own non-finite number validation`() {
        val strict = object : ComponentCodec<Position> {
            override val key: ComponentKey<Position> = positionKey

            override fun encode(value: Position): JsonNode {
                if (!value.x.isFinite() || !value.y.isFinite()) {
                    throw IllegalArgumentException("Position must be finite")
                }
                return EcsSnapshotJson.mapper.valueToTree(value)
            }

            override fun decode(node: JsonNode): Position =
                Position(node.path("x").asDouble(), node.path("y").asDouble())
        }
        val world = EcsWorld()
        world.add(world.create(), positionKey, Position(Double.NaN, 1.0))

        assertSnapshotError(EcsSnapshotErrorCode.CODEC_FAILED) {
            EcsSnapshotCodec(EcsCodecRegistry.of(strict)).saveToString(world)
        }
    }

    @Test
    fun `duplicate codec registration is rejected`() {
        assertSnapshotError(EcsSnapshotErrorCode.DUPLICATE_COMPONENT) {
            EcsCodecRegistry.of(positionCodec, JacksonComponentCodec.of(positionKey))
        }
    }

    @Test
    fun `loadInto leaves a rejected target untouched`() {
        val target = EcsWorld()
        val existing = target.create()
        target.add(existing, positionKey, Position(4.0, 5.0))
        val json = codec.saveToString(EcsWorld())

        assertSnapshotError(EcsSnapshotErrorCode.INVALID_ENTITY) {
            codec.loadInto(target, json)
        }
        assertEquals(listOf(existing), target.entities())
        assertEquals(Position(4.0, 5.0), target.get(existing, positionKey))
        assertEquals(1, target.aliveCount)
    }

    @Test
    fun `known components load from a sorted document`() {
        val json = document(
            entities = listOf(EntityId(0, 0)),
            components = listOf(
                componentJson(
                    positionKey.name,
                    listOf(entryJson(0, 0, """{"x":1.0,"y":2.0}""")),
                ),
            ),
        )
        val loaded = codec.load(json)
        assertTrue(loaded.entities().isNotEmpty())
    }

    private fun document(
        entities: List<EntityId> = emptyList(),
        components: List<String> = emptyList(),
        freeSlots: List<EntityId> = emptyList(),
    ): String {
        val entityJson = entities.joinToString(",") {
            """{"index":${it.index},"generation":${it.generation}}"""
        }
        val freeJson = freeSlots.joinToString(",") {
            """{"index":${it.index},"generation":${it.generation}}"""
        }
        val freeField = if (freeSlots.isEmpty()) "" else ""","freeSlots":[$freeJson]"""
        return """{"format":"oncraft.ecs","version":1,""" +
            """"entities":[$entityJson],"components":[${components.joinToString(",")}]""" +
            freeField +
            "}"
    }

    private fun componentJson(key: String, entries: List<String>): String =
        """{"key":"$key","entries":[${entries.joinToString(",")}]}"""

    private fun entryJson(index: Int, generation: Int, value: String): String =
        """{"entityIndex":$index,"entityGeneration":$generation,"value":$value}"""
}
