package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PocketHostCheckpointTest {

    @Test
    fun `representative two-pocket checkpoint round trips canonically and preserves full precision`() {
        val xBits = 0x3ff0000000000001L // 1.0000000000000002
        val negZero = -0.0
        val worldA = NetworkWorldState(
            tick = 12L,
            players = listOf(
                PlayerWorldState("player-1", Double.fromBits(xBits), negZero, 0.5, -0.25, 0.0, 0.0, 0.0, 0.0),
            ),
        )
        val worldB = NetworkWorldState(
            tick = 3L,
            players = listOf(
                PlayerWorldState("player-2", 10.0, 20.0, 0.0, 0.0, -1.5, 0.0, 0.0, 0.0),
            ),
        )
        val checkpoint = PocketHostCheckpoint(
            hostTick = 12L,
            seed = 99L,
            maxPlayers = 8,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = 7L, // high-water after removed player (location 7 not present)
            pockets = listOf(
                PocketCheckpointEntry(
                    pocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
                    localTick = 12L,
                    policy = PocketTimePolicy.REALTIME,
                    policyGeneration = 0L,
                    world = worldA,
                ),
                PocketCheckpointEntry(
                    pocketId = "pocket-b",
                    localTick = 3L,
                    policy = PocketTimePolicy.paused(),
                    policyGeneration = 2L,
                    world = worldB,
                ),
            ),
            locations = listOf(
                PlayerLocation("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID, 0L),
                PlayerLocation("player-2", "pocket-b", 5L),
            ),
            journal = JournalCheckpoint(
                nextSequence = 11L,
                retained = listOf(
                    PocketEventEnvelope(9L, 11L, "retired-pocket", 4L, "evt-9", "old", "p", PocketEventScope.CAMPAIGN),
                    PocketEventEnvelope(10L, 12L, PlayerLocationRegistry.DEFAULT_POCKET_ID, 12L, "evt-10", "new", "", PocketEventScope.LOCAL_POCKET),
                ),
            ),
        )

        val encoded1 = PocketHostCheckpointCodec.encode(checkpoint).getOrThrow()
        val encoded2 = PocketHostCheckpointCodec.encode(checkpoint).getOrThrow()
        assertEquals(encoded1, encoded2, "canonical encoding must be deterministic")

        val decoded = PocketHostCheckpointCodec.decode(encoded1).getOrThrow()
        assertEquals(encoded1, PocketHostCheckpointCodec.encode(decoded).getOrThrow())
        assertEquals(listOf(PlayerLocationRegistry.DEFAULT_POCKET_ID, "pocket-b"), decoded.pockets.map { it.pocketId })
        assertEquals(listOf("player-1", "player-2"), decoded.locations.map { it.playerId })

        val p1 = decoded.pockets.first { it.pocketId == PlayerLocationRegistry.DEFAULT_POCKET_ID }.world.players.single()
        assertEquals(xBits, p1.x.toBits(), "full precision double bits must round-trip")
        assertEquals(negZero.toBits(), p1.y.toBits(), "signed zero must round-trip")
        assertTrue(p1.y == 0.0)
        assertTrue(1.0 / p1.y < 0.0, "negative zero sign must be preserved")

        assertEquals(7L, decoded.registryGeneration)
        assertEquals("retired-pocket", decoded.journal.retained.first().sourcePocketId)
        assertEquals(11L, decoded.journal.nextSequence)
        assertEquals(listOf(9L, 10L), decoded.journal.retained.map { it.sequence })
    }

    @Test
    fun `empty journal and retention gap boundaries are valid`() {
        val base = minimalCheckpoint()
        val empty = base.copy(journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()))
        val encoded = PocketHostCheckpointCodec.encode(empty).getOrThrow()
        val decoded = PocketHostCheckpointCodec.decode(encoded).getOrThrow()
        assertEquals(1L, decoded.journal.nextSequence)
        assertTrue(decoded.journal.retained.isEmpty())

        // retention gap: nextSequence advanced beyond retained window, but retained is contiguous
        val gapped = base.copy(
            hostTick = 20L,
            pockets = base.pockets.map { it.copy(localTick = 20L, world = it.world.copy(tick = 20L)) },
            journal = JournalCheckpoint(nextSequence = 101L, retained = listOf(
                PocketEventEnvelope(100L, 20L, PlayerLocationRegistry.DEFAULT_POCKET_ID, 20L, "evt-100", "t", "", PocketEventScope.CAMPAIGN),
            )),
        )
        val decodedGap = PocketHostCheckpointCodec.decode(PocketHostCheckpointCodec.encode(gapped).getOrThrow()).getOrThrow()
        assertEquals(101L, decodedGap.journal.nextSequence)
        assertEquals(listOf(100L), decodedGap.journal.retained.map { it.sequence })
    }

    @Test
    fun `invalid checkpoints are rejected without mutation`() {
        val base = minimalCheckpointWithPlayer()
        val originalPockets = base.pockets.toList()
        val originalLocations = base.locations.toList()

        val badCases = listOf(
            base.copy(version = 2),
            base.copy(maxPlayers = 0),
            base.copy(maxPlayers = 9),
            base.copy(defaultPocketId = "other"),
            base.copy(pockets = base.pockets + base.pockets.first()), // duplicate pocket id
            base.copy(pockets = base.pockets.map { it.copy(pocketId = " bad id ") }),
            base.copy(pockets = emptyList()),
            base.copy(locations = base.locations + base.locations.first()), // duplicate player
            base.copy(locations = listOf(PlayerLocation("player-1", "missing", 0L))),
            base.copy(registryGeneration = -1L),
            base.copy(pockets = base.pockets.map { it.copy(world = it.world.copy(tick = 99L), localTick = 99L) }), // > hostTick
            base.copy(pockets = base.pockets.map { it.copy(world = it.world.copy(players = it.world.players.map { p -> p.copy(thrust = 0.1) })) }),
            base.copy(journal = JournalCheckpoint(nextSequence = 2L, retained = emptyList())), // empty must be 1
            base.copy(journal = JournalCheckpoint(nextSequence = 3L, retained = listOf(
                PocketEventEnvelope(1L, 1L, PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, "evt-1", "t", "", PocketEventScope.LOCAL_POCKET),
                PocketEventEnvelope(1L, 1L, PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, "evt-2", "t", "", PocketEventScope.LOCAL_POCKET),
            ))), // duplicate/noncontiguous sequence
            base.copy(journal = JournalCheckpoint(nextSequence = 3L, retained = listOf(
                PocketEventEnvelope(1L, 1L, PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, "evt-1", "t", "", PocketEventScope.LOCAL_POCKET),
                PocketEventEnvelope(2L, 1L, PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, "evt-1", "t2", "", PocketEventScope.LOCAL_POCKET),
            ))), // duplicate event id
        )

        for (bad in badCases) {
            val result = PocketHostCheckpointCodec.encode(bad)
            assertTrue(result is Result.Failure, "expected failure for $bad")
        }

        // original not mutated
        assertEquals(originalPockets, base.pockets)
        assertEquals(originalLocations, base.locations)
    }

    @Test
    fun `malformed tampered trailing oversize and duplicate keys are rejected`() {
        val good = PocketHostCheckpointCodec.encode(minimalCheckpoint()).getOrThrow()

        assertTrue(PocketHostCheckpointCodec.decode("") is Result.Failure)
        assertTrue(PocketHostCheckpointCodec.decode("{") is Result.Failure)
        assertTrue(PocketHostCheckpointCodec.decode("$good\n{}") is Result.Failure) // trailing token
        assertTrue(PocketHostCheckpointCodec.decode("null") is Result.Failure)

        // unknown field
        val unknown = good.removeSuffix("}") + ",\"extra\":1}"
        assertTrue(PocketHostCheckpointCodec.decode(unknown) is Result.Failure)

        // duplicate key
        val dupKey = """{"version":1,"version":1,"hostTick":1,"seed":1,"maxPlayers":8,"defaultPocketId":"default","registryGeneration":0,"pockets":[{"pocketId":"default","localTick":1,"policy":{"mode":"REALTIME","cadenceTicks":1},"policyGeneration":0,"world":{"tick":1,"players":[]}}],"locations":[],"journal":{"nextSequence":1,"retained":[]}}"""
        assertTrue(PocketHostCheckpointCodec.decode(dupKey) is Result.Failure)

        // oversize
        val bigPayload = "x".repeat(PocketHostCheckpoint.MAX_JSON_BYTES + 10)
        val oversize = """{"version":1,"hostTick":1,"seed":1,"maxPlayers":8,"defaultPocketId":"default","registryGeneration":0,"pockets":[{"pocketId":"default","localTick":1,"policy":{"mode":"REALTIME","cadenceTicks":1},"policyGeneration":0,"world":{"tick":1,"players":[]}}],"locations":[],"journal":{"nextSequence":1,"retained":[{"sequence":1,"hostTick":1,"sourcePocketId":"default","localTick":1,"eventId":"e1","type":"t","payload":"$bigPayload","scope":"CAMPAIGN"}]}}"""
        assertTrue(PocketHostCheckpointCodec.decode(oversize) is Result.Failure)

        // tampered: local tick > host tick
        val tampered = good.replace("\"hostTick\":1", "\"hostTick\":0")
        assertTrue(PocketHostCheckpointCodec.decode(tampered) is Result.Failure)

        // nonfinite double
        val badDouble = good.replace("\"players\":[]", "\"players\":[{\"id\":\"player-1\",\"x\":1,\"y\":2,\"vx\":3,\"vy\":4,\"heading\":0.0,\"thrust\":0.0,\"turn\":0.0,\"brake\":0.0}]")
            .replace("\"locations\":[]", "\"locations\":[{\"playerId\":\"player-1\",\"pocketId\":\"default\",\"generation\":0}]")
            .replace("\"x\":1", "\"x\":1e309")
        // may parse as Infinity -> rejected
        assertTrue(PocketHostCheckpointCodec.decode(badDouble) is Result.Failure)
    }

    @Test
    fun `location high-water matches registry and same version admissions are accepted`() {
        val base = minimalCheckpointWithPlayer()
        // high-water below present location generation is rejected
        val bad = base.copy(registryGeneration = 0L, locations = listOf(PlayerLocation("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L)))
        assertTrue(PocketHostCheckpointCodec.encode(bad) is Result.Failure)

        val ok = base.copy(registryGeneration = 5L, locations = listOf(PlayerLocation("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L)))
        assertIs<Result.Success<String>>(PocketHostCheckpointCodec.encode(ok))

        val registry = PlayerLocationRegistry()
        val a = registry.ensureAssigned("player-1")
        val b = registry.ensureAssigned("player-2")
        assertEquals(a.generation, b.generation)
        val two = minimalCheckpoint().copy(
            locations = listOf(a,b),
            pockets = minimalCheckpoint().pockets.map { it.copy(world = it.world.copy(players = twoPlayerCheckpoint().pockets.flatMap { p -> p.world.players })) }
        )
        assertEquals(two, PocketHostCheckpointCodec.decode(PocketHostCheckpointCodec.encode(two).getOrThrow()).getOrThrow())
    }

    @Test
    fun canonicalHostIdentifiersPreserveUnicodeAndRejectNoncanonicalDTOs() {
        val base = twoPlayerCheckpoint()
        val pocket = "Система Альфа"
        val cp = base.copy(pockets = base.pockets.map { if(it.pocketId == "pocket-b") it.copy(pocketId=pocket) else it },
            locations = base.locations.map { if(it.pocketId=="pocket-b") it.copy(pocketId=pocket) else it })
        val registry = PlayerLocationRegistry()
        assertIs<Result.Success<String>>(registry.registerPocket(pocket))
        assertEquals(cp, PocketHostCheckpointCodec.decode(PocketHostCheckpointCodec.encode(cp).getOrThrow()).getOrThrow())
        assertIs<Result.Failure>(PocketHostCheckpointCodec.encode(cp.copy(pockets=cp.pockets.reversed())))
        assertIs<Result.Failure>(PocketHostCheckpointCodec.encode(cp.copy(defaultPocketId=" default ")))
        assertIs<Result.Failure>(PocketHostCheckpointCodec.encode(cp.copy(hostTick=Long.MAX_VALUE)))
        assertIs<Result.Failure>(PocketHostCheckpointCodec.encode(cp.copy(maxPlayers=1)))
    }

    @Test
    fun codecRejectsOversizedEncodedEscapedStringsAndExcessiveNesting() {
        val base = minimalCheckpoint()
        val events=(1..256).map { i ->
            PocketEventEnvelope(i.toLong(),1L,"x"+"\u0000".repeat(255),1L,"id"+i+"\u0000".repeat(120),
                "\u0000".repeat(128), "\u0000".repeat(512),PocketEventScope.CAMPAIGN)
        }
        assertIs<Result.Failure>(PocketHostCheckpointCodec.encode(base.copy(journal=JournalCheckpoint(257L, events))))
        assertIs<Result.Failure>(PocketHostCheckpointCodec.decode("[".repeat(64)+"]".repeat(64)))
    }

    private fun minimalCheckpoint(): PocketHostCheckpoint = PocketHostCheckpoint(
        hostTick = 1L,
        seed = 1L,
        maxPlayers = 8,
        defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
        registryGeneration = 0L,
        pockets = listOf(
            PocketCheckpointEntry(
                pocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
                localTick = 1L,
                policy = PocketTimePolicy.REALTIME,
                policyGeneration = 0L,
                world = NetworkWorldState(tick = 1L, players = emptyList()),
            ),
        ),
        locations = emptyList(),
        journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
    )

    private fun minimalCheckpointWithPlayer(): PocketHostCheckpoint = PocketHostCheckpoint(
        hostTick = 1L,
        seed = 1L,
        maxPlayers = 8,
        defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
        registryGeneration = 0L,
        pockets = listOf(
            PocketCheckpointEntry(
                pocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
                localTick = 1L,
                policy = PocketTimePolicy.REALTIME,
                policyGeneration = 0L,
                world = NetworkWorldState(tick = 1L, players = listOf(PlayerWorldState("player-1", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))),
            ),
        ),
        locations = listOf(PlayerLocation("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID, 0L)),
        journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
    )

    private fun twoPlayerCheckpoint(): PocketHostCheckpoint = PocketHostCheckpoint(
        hostTick = 2L,
        seed = 1L,
        maxPlayers = 8,
        defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
        registryGeneration = 2L,
        pockets = listOf(
            PocketCheckpointEntry(
                pocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
                localTick = 2L,
                policy = PocketTimePolicy.REALTIME,
                policyGeneration = 0L,
                world = NetworkWorldState(tick = 2L, players = listOf(PlayerWorldState("player-1", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))),
            ),
            PocketCheckpointEntry(
                pocketId = "pocket-b",
                localTick = 1L,
                policy = PocketTimePolicy.paused(),
                policyGeneration = 0L,
                world = NetworkWorldState(tick = 1L, players = listOf(PlayerWorldState("player-2", 1.0, 2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))),
            ),
        ),
        locations = listOf(
            PlayerLocation("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L),
            PlayerLocation("player-2", "pocket-b", 2L),
        ),
        journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
    )

    private fun <T> Result<T>.getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> error("Expected success but got ${error.message}")
    }
}
