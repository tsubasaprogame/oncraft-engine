package org.oncraft.world.pocket

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import org.oncraft.world.db.WorldDatabase

class PlainPocketWorldRepositoryTest {

    private data class CounterState(val tick: Long, val counters: List<Int>)

    private object CounterCodec : PocketSnapshotCodec<CounterState> {
        override val format: String = "oncraft.counter.v1"
        override fun encode(value: CounterState): String =
            "tick=${value.tick};counters=${value.counters.joinToString(",")}"

        override fun decode(payload: String): CounterState {
            val parts = payload.split(';')
            require(parts.size == 2 && parts[0].startsWith("tick=") && parts[1].startsWith("counters=")) {
                "bad payload: $payload"
            }
            val tick = parts[0].removePrefix("tick=").toLong()
            val counters = parts[1].removePrefix("counters=")
                .takeIf { it.isNotEmpty() }
                ?.split(",")
                ?.map { it.toInt() }
                ?: emptyList()
            return CounterState(tick, counters)
        }
    }

    private fun meta() = PocketWorldMeta(
        id = PocketWorldId("plain"),
        name = "Plain",
        seed = 7L,
        createdTick = 0L,
        metadata = mapOf("kind" to "counter"),
    )

    @Test
    fun `plain state round trips across reopen with stable checksum`() {
        val path = TestDirs.databasePath("plain-reopen")
        val id = PocketWorldId("plain")
        val initial = CounterState(tick = 0L, counters = listOf(0, 1, 2))
        val saved = CounterState(tick = 5L, counters = listOf(5, 6, 7))

        val expectedInfo: PocketWorldInfo
        val expectedChecksums: PocketWorldChecksums

        WorldDatabase.open(path).use { db ->
            val repo = TypedPocketWorldRepository(db, CounterCodec)
            repo.createWithSnapshot(meta(), tick = 0L, world = initial)
            repo.saveSnapshot(id, 5L, saved)
            expectedInfo = repo.info(id)
            expectedChecksums = repo.checksums(id)
        }

        WorldDatabase.open(path).use { db ->
            val repo = TypedPocketWorldRepository(db, CounterCodec)
            assertEquals(saved, repo.loadSnapshot(id, 5L))
            assertEquals(initial, repo.loadSnapshot(id, 0L))
            assertEquals(expectedInfo, repo.info(id))
            assertEquals(expectedChecksums, repo.checksums(id))
        }
    }

    @Test
    fun `wrong format is rejected for plain codec`() {
        WorldDatabase.openInMemory().use { db ->
            val repo = TypedPocketWorldRepository(db, CounterCodec)
            val id = PocketWorldId("plain")
            repo.createWithSnapshot(meta(), 0L, CounterState(0L, listOf(1)))

            val other = TypedPocketWorldRepository(db, object : PocketSnapshotCodec<CounterState> {
                override val format: String = "oncraft.counter.v2"
                override fun encode(value: CounterState): String = CounterCodec.encode(value)
                override fun decode(payload: String): CounterState = CounterCodec.decode(payload)
            })

            val err = assertFailsWith<PocketWorldException> { other.loadSnapshot(id, 0L) }
            assertEquals(PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH, err.code)
        }
    }

    @Test
    fun `generic and ecs repositories share database without ecs type in plain path`() {
        WorldDatabase.openInMemory().use { db ->
            val plain = TypedPocketWorldRepository(db, CounterCodec)
            val ecs = PocketWorldRepository(db, PocketDemoWorld.codec())
            val plainId = PocketWorldId("plain")
            val ecsId = PocketWorldId("ecs")

            plain.createWithSnapshot(meta(), 0L, CounterState(0L, listOf(1)))
            ecs.createWithSnapshot(PocketWorldMeta(id = ecsId, name = "Ecs", seed = 1, createdTick = 0), 0L, PocketDemoWorld.create())

            assertEquals(listOf("ecs", "plain"), db.listWorlds().map { it.id })
            assertEquals(CounterState(0L, listOf(1)), plain.loadSnapshot(plainId, 0L))
            assertNotEquals(0, ecs.loadSnapshot(ecsId, 0L).aliveCount)
        }
    }

    @Test
    fun `metadata json bytes stay canonical across reopen`() {
        val path = TestDirs.databasePath("plain-meta")
        val meta = PocketWorldMeta(
            id = PocketWorldId("plain"),
            name = "Plain",
            seed = 7L,
            createdTick = 0L,
            metadata = linkedMapOf(
                "z-last" to "line\n\"quote\" \\ backslash / slash",
                "a-first" to "Привет 🚀",
            ),
        )
        // Sorted-key, compact JSON; same default Jackson mapper contract as production.
        val expected = com.fasterxml.jackson.databind.ObjectMapper()
            .enable(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .writeValueAsString(meta.metadata.toSortedMap())

        WorldDatabase.open(path).use { db ->
            TypedPocketWorldRepository(db, CounterCodec)
                .createWithSnapshot(meta, 0L, CounterState(0L, listOf(1)))
            val stored = db.getWorld("plain")?.metadataJson
            assertEquals(expected, stored)
            assertEquals(expected.toByteArray(Charsets.UTF_8).toList(), stored?.toByteArray(Charsets.UTF_8)?.toList())
        }

        WorldDatabase.open(path).use { db ->
            val stored = db.getWorld("plain")?.metadataJson
            assertEquals(expected, stored)
            val loaded = TypedPocketWorldRepository(db, CounterCodec).world(PocketWorldId("plain"))
            assertEquals(meta.metadata.toSortedMap(), loaded?.metadata)
        }
    }
}
