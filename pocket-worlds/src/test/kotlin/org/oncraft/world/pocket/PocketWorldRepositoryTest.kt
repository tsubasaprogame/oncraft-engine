package org.oncraft.world.pocket

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.EntityId
import org.oncraft.ecs.save.EcsCodecRegistry
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.EcsSnapshotFormat
import org.oncraft.ecs.save.JacksonComponentCodec
import org.oncraft.world.db.WorldDatabase

class PocketWorldRepositoryTest {

    private fun meta(
        id: String = "alpha",
        name: String = "Alpha",
        seed: Long = 42L,
        createdTick: Long = 0L,
        metadata: Map<String, String> = mapOf("biome" to "desert", "owner" to "tester"),
    ): PocketWorldMeta = PocketWorldMeta(
        id = PocketWorldId(id),
        name = name,
        seed = seed,
        createdTick = createdTick,
        metadata = metadata,
    )

    private fun repository(database: WorldDatabase): PocketWorldRepository =
        PocketWorldRepository(database, PocketDemoWorld.codec())

    @Test
    fun `create with snapshot restores the exact ECS world`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val world = PocketDemoWorld.create()
            PocketDemoWorld.advance(world, 1L)
            PocketDemoWorld.advance(world, 2L)
            val expected = PocketDemoWorld.codec().saveToString(world)

            repository.createWithSnapshot(meta(), tick = 0L, world = world)
            val loaded = repository.loadSnapshot(PocketWorldId("alpha"), 0L)

            assertEquals(world.entities(), loaded.entities())
            assertEquals(world.freeSlots(), loaded.freeSlots())
            assertEquals(world.aliveCount, loaded.aliveCount)
            assertEquals(world.slotCount(), loaded.slotCount())
            assertEquals(expected, PocketDemoWorld.codec().saveToString(loaded))

            val scout = loaded.entities().first()
            val builder = EntityId(1, 1)
            assertEquals(PocketDemoPosition(2, 3), loaded.get(scout, PocketDemoWorld.positionKey))
            assertEquals(PocketDemoHealth(9, 10), loaded.get(scout, PocketDemoWorld.healthKey))
            assertEquals(PocketDemoTag("scout"), loaded.get(scout, PocketDemoWorld.tagKey))
            assertEquals(PocketDemoTag("builder"), loaded.get(builder, PocketDemoWorld.tagKey))
            assertNull(loaded.get(EntityId(3, 0), PocketDemoWorld.positionKey))

            // Free slot 5 generation 1 must be reused rather than reset.
            assertEquals(EntityId(5, 1), loaded.create())
        }
    }

    @Test
    fun `world metadata round-trips with canonical metadata order`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val created = meta()
            repository.createWithSnapshot(created, 0L, PocketDemoWorld.create())

            val stored = repository.world(created.id) ?: error("world missing")
            assertEquals(created, stored)
            assertEquals(created.metadata.toSortedMap(), stored.metadata)
            assertEquals(listOf(created), repository.listWorlds())
        }
    }

    @Test
    fun `multiple snapshots are ordered overwrite by tick and latest is the highest`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val world = PocketDemoWorld.create()
            repository.createWithSnapshot(meta(), 0L, world)

            PocketDemoWorld.advance(world, 1L)
            val firstAtTen = repository.saveSnapshot(PocketWorldId("alpha"), 10L, world)
            PocketDemoWorld.advance(world, 2L)
            val atFiveBefore = repository.saveSnapshot(PocketWorldId("alpha"), 5L, world)
            PocketDemoWorld.advance(world, 3L)
            val overwritten = repository.saveSnapshot(PocketWorldId("alpha"), 5L, world)

            assertEquals(listOf(0L, 5L, 10L), repository.listSnapshots(PocketWorldId("alpha")).map { it.tick })
            assertEquals(10L, repository.latestSnapshot(PocketWorldId("alpha"))?.tick)
            assertEquals(firstAtTen.payload, repository.listSnapshots(PocketWorldId("alpha")).last().payload)
            assertEquals(overwritten.payload, repository.listSnapshots(PocketWorldId("alpha"))[1].payload)
            assertNotEquals(atFiveBefore.payload, overwritten.payload)
            assertEquals(PocketWorldId("alpha"), repository.latestSnapshot(PocketWorldId("alpha"))?.worldId)
            assertEquals(EcsSnapshotFormat.FORMAT, repository.latestSnapshot(PocketWorldId("alpha"))?.format)
        }
    }

    @Test
    fun `cells keep key assembly ordering and LOD variants`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val id = PocketWorldId("alpha")
            repository.createWithSnapshot(meta(), 0L, PocketDemoWorld.create())

            repository.putCell(id, 3L, -2L, 0, byteArrayOf(3), updatedTick = 7L)
            repository.putCell(id, -1L, 2L, 0, byteArrayOf(1), updatedTick = 8L)
            repository.putCell(id, 3L, -2L, 1, byteArrayOf(4), updatedTick = 9L)
            repository.putCell(id, 0L, 0L, 0, byteArrayOf(2), updatedTick = 10L)

            val cells = repository.listCells(id)
            assertEquals(listOf(-1L, 0L, 3L, 3L), cells.map { it.cellX })
            assertEquals(listOf(0, 0, 0, 1), cells.map { it.lod })
            assertTrue(cells[2].payload.contentEquals(byteArrayOf(3)))
            assertTrue(cells[3].payload.contentEquals(byteArrayOf(4)))
            assertEquals(9L, repository.getCell(id, 3L, -2L, 1)?.updatedTick)
            assertNull(repository.getCell(id, 3L, -2L, 2))
        }
    }

    @Test
    fun `command journal preserves tick and sequence order`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val id = PocketWorldId("alpha")
            repository.createWithSnapshot(meta(), 0L, PocketDemoWorld.create())

            repository.appendCommand(id, 10L, 1L, byteArrayOf(3))
            repository.appendCommand(id, 5L, 0L, byteArrayOf(1))
            repository.appendCommand(id, 10L, 0L, byteArrayOf(2))

            assertEquals(
                listOf(5L to 0L, 10L to 0L, 10L to 1L),
                repository.listCommands(id).map { it.tick to it.sequence },
            )
            assertEquals(
                org.oncraft.world.db.WorldDbErrorCode.DUPLICATE,
                assertFailsWith<org.oncraft.world.db.WorldDbException> {
                    repository.appendCommand(id, 10L, 1L, byteArrayOf(9))
                }.code,
            )
        }
    }

    @Test
    fun `world info is stable and counts snapshots cells and commands`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val id = PocketWorldId("alpha")
            repository.createWithSnapshot(meta(), 0L, PocketDemoWorld.create())
            repository.putCell(id, 0L, 0L, 0, byteArrayOf(1), 0L)
            repository.appendCommand(id, 0L, 0L, byteArrayOf(1))

            val info = repository.info(id)
            assertEquals(listOf(0L), info.snapshotTicks)
            assertEquals(1, info.cellCount)
            assertEquals(1, info.commandCount)
            assertEquals(
                """
                world=alpha
                name=Alpha
                seed=42
                createdTick=0
                snapshots=0
                cells=1
                commands=1
                """.trimIndent(),
                info.toText(),
            )
        }
    }

    @Test
    fun `file database reopens with snapshots cells and commands intact`() {
        val path = TestDirs.databasePath("reopen-all")
        val id = PocketWorldId("alpha")
        val world = PocketDemoWorld.create()
        PocketDemoWorld.advance(world, 1L)
        val payload = PocketDemoWorld.codec().saveToString(world)

        WorldDatabase.open(path).use { database ->
            val repository = repository(database)
            repository.createWithSnapshot(meta(), 0L, PocketDemoWorld.create())
            repository.saveSnapshot(id, 1L, world)
            repository.putCell(id, -1L, 2L, 0, byteArrayOf(7, 8), updatedTick = 1L)
            repository.putCell(id, 2L, 0L, 1, byteArrayOf(9), updatedTick = 1L)
            repository.appendCommand(id, 1L, 0L, byteArrayOf(1))
            repository.appendCommand(id, 1L, 1L, byteArrayOf(2))
        }

        WorldDatabase.open(path).use { database ->
            val repository = repository(database)
            assertEquals(listOf(0L, 1L), repository.listSnapshots(id).map { it.tick })
            assertEquals(payload, repository.loadSnapshot(id, 1L).let { PocketDemoWorld.codec().saveToString(it) })
            assertEquals(listOf(-1L, 2L), repository.listCells(id).map { it.cellX })
            assertEquals(listOf(0L, 1L), repository.listCommands(id).map { it.sequence })
            assertEquals(WorldDatabase.CURRENT_SCHEMA_VERSION, database.schemaVersion())
            assertEquals(listOf(1, 2), database.appliedMigrations())
        }
    }

    @Test
    fun `missing world and missing snapshot have distinct errors`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val missing = PocketWorldId("missing")

            assertEquals(
                PocketWorldErrorCode.WORLD_NOT_FOUND,
                assertFailsWith<PocketWorldException> { repository.loadSnapshot(missing, 0L) }.code,
            )
            assertNull(repository.latestSnapshotOrNullForTest(missing))

            repository.createWithSnapshot(meta(), 0L, PocketDemoWorld.create())
            assertEquals(
                PocketWorldErrorCode.SNAPSHOT_NOT_FOUND,
                assertFailsWith<PocketWorldException> {
                    repository.loadSnapshot(PocketWorldId("alpha"), 7L)
                }.code,
            )
        }
    }

    @Test
    fun `a snapshot ref from another world is rejected by the mismatch guard`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            repository.createWithSnapshot(meta("alpha"), 0L, PocketDemoWorld.create())
            val alphaRef = repository.latestSnapshot(PocketWorldId("alpha")) ?: error("missing ref")

            val foreign = PocketWorldSnapshotRef(
                worldId = PocketWorldId("beta"),
                tick = alphaRef.tick,
                format = alphaRef.format,
                payload = alphaRef.payload,
            )
            assertEquals(
                PocketWorldErrorCode.SNAPSHOT_WORLD_MISMATCH,
                assertFailsWith<PocketWorldException> {
                    repository.loadSnapshot(PocketWorldId("alpha"), foreign)
                }.code,
            )
        }
    }

    @Test
    fun `tick before creation is rejected before writing`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val created = meta(createdTick = 5L)

            assertEquals(
                PocketWorldErrorCode.INVALID,
                assertFailsWith<PocketWorldException> {
                    repository.createWithSnapshot(created, 4L, PocketDemoWorld.create())
                }.code,
            )
            assertNull(repository.world(created.id))
        }
    }

    @Test
    fun `missing codec on create leaves no world behind`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val world = EcsWorld()
            val entity = world.create()
            world.add(entity, secretKey, Secret("hidden"))

            val error = assertFailsWith<PocketWorldException> {
                repository.createWithSnapshot(meta(), 0L, world)
            }
            assertEquals(PocketWorldErrorCode.MISSING_CODEC, error.code)
            assertNull(repository.world(PocketWorldId("alpha")))
            assertEquals(emptyList(), repository.listWorlds())
        }
    }

    @Test
    fun `missing codec on load is reported explicitly`() {
        val path = TestDirs.databasePath("missing-codec-load")
        WorldDatabase.open(path).use { database ->
            repository(database).createWithSnapshot(meta(), 0L, PocketDemoWorld.create())
        }

        val reduced = EcsSnapshotCodec(
            EcsCodecRegistry.of(JacksonComponentCodec.of(PocketDemoWorld.positionKey)),
        )
        WorldDatabase.open(path).use { database ->
            val repository = PocketWorldRepository(database, reduced)
            assertEquals(
                PocketWorldErrorCode.MISSING_CODEC,
                assertFailsWith<PocketWorldException> {
                    repository.loadSnapshot(PocketWorldId("alpha"), 0L)
                }.code,
            )
        }
    }

    @Test
    fun `unsupported stored format is rejected before decoding`() {
        WorldDatabase.openInMemory().use { database ->
            val repository = repository(database)
            val id = PocketWorldId("alpha")
            repository.create(meta(id.value))
            database.putSnapshot(
                org.oncraft.world.db.WorldSnapshotRecord("alpha", 0L, "other.format", "{}"),
            )

            assertEquals(
                PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH,
                assertFailsWith<PocketWorldException> { repository.loadSnapshot(id, 0L) }.code,
            )
        }
    }

    @Test
    fun `checksums are deterministic across insertion order and reopen`() {
        val firstPath = TestDirs.databasePath("checksum-first")
        val secondPath = TestDirs.databasePath("checksum-second")
        val id = PocketWorldId("alpha")

        val first = run {
            WorldDatabase.open(firstPath).use { database ->
                val repository = repository(database)
                val world = PocketDemoWorld.create()
                repository.createWithSnapshot(meta(), 0L, world)
                PocketDemoWorld.advance(world, 1L)
                repository.saveSnapshot(id, 5L, world)
                repository.putCell(id, 0L, 0L, 0, byteArrayOf(1), 5L)
                repository.putCell(id, -1L, 2L, 0, byteArrayOf(2), 5L)
                repository.appendCommand(id, 5L, 0L, byteArrayOf(3))
                repository.checksums(id)
            }
        }

        val second = run {
            WorldDatabase.open(secondPath).use { database ->
                val repository = repository(database)
                val world = PocketDemoWorld.create()
                // Same content, opposite write order within each ordered category.
                PocketDemoWorld.advance(world, 1L)
                repository.create(meta(id.value))
                database.putSnapshot(
                    org.oncraft.world.db.WorldSnapshotRecord(
                        id.value,
                        5L,
                        EcsSnapshotFormat.FORMAT,
                        PocketDemoWorld.codec().saveToString(world),
                    ),
                )
                database.putSnapshot(
                    org.oncraft.world.db.WorldSnapshotRecord(
                        id.value,
                        0L,
                        EcsSnapshotFormat.FORMAT,
                        PocketDemoWorld.codec().saveToString(PocketDemoWorld.create()),
                    ),
                )
                repository.putCell(id, -1L, 2L, 0, byteArrayOf(2), 5L)
                repository.putCell(id, 0L, 0L, 0, byteArrayOf(1), 5L)
                repository.appendCommand(id, 5L, 0L, byteArrayOf(3))
                repository.checksums(id)
            }
        }

        assertEquals(first, second)

        WorldDatabase.open(firstPath).use { database ->
            assertEquals(first, repository(database).checksums(id))
        }
    }

    private fun PocketWorldRepository.latestSnapshotOrNullForTest(id: PocketWorldId): PocketWorldSnapshotRef? =
        if (world(id) == null) null else latestSnapshot(id)

    private data class Secret(val value: String)

    private companion object {
        val secretKey = ComponentKey.of<Secret>()
    }
}
