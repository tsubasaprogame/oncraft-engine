package org.oncraft.world.pocket

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.CheckpointablePocketRuntime
import org.oncraft.net.mode.FramedServer
import org.oncraft.net.mode.NetServerFactory
import org.oncraft.net.mode.NetworkClient
import org.oncraft.net.mode.NetworkHost
import org.oncraft.net.mode.PlaintextNetTransportFactory
import org.oncraft.net.mode.PlayerLocationRegistry
import org.oncraft.net.mode.PocketEventDraft
import org.oncraft.net.mode.PocketEventScope
import org.oncraft.net.mode.PocketHostCheckpoint
import org.oncraft.net.mode.PocketHostCheckpointCodec
import org.oncraft.net.mode.PocketRuntimeCheckpointFactory
import org.oncraft.net.mode.PocketStepContext
import org.oncraft.net.mode.PocketTimePolicy
import org.oncraft.world.db.WorldDatabase
import org.oncraft.world.db.WorldSnapshotRecord
import java.net.InetAddress
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NetworkHostRepositoryCheckpointTest {

    private class CountingServerFactory(
        private val delegate: NetServerFactory = PlaintextNetTransportFactory,
    ) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls++
            return delegate.bind(port, maxFrameBytes)
        }
        override fun bind(bindAddress: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls++
            return delegate.bind(bindAddress, port, maxFrameBytes)
        }
    }

    private class CounterRuntime(
        override val checkpointTypeId: String,
        override val checkpointSchemaVersion: Int = 1,
        initial: Int = 0,
        private val eventType: String,
        private val scope: PocketEventScope,
    ) : CheckpointablePocketRuntime {
        var counter: Int = initial
        var failCapture: Boolean = false
        override fun onPocketStep(context: PocketStepContext) {
            counter += 1
            context.stageEvent(
                PocketEventDraft("evt-$checkpointTypeId-${context.localTick}", eventType, "c=$counter", scope)
            ).getOrThrow()
        }
        override fun captureCheckpointPayload(): Result<String> {
            if (failCapture) return Result.Failure(OnCraftError.ValidationError("capture failed"))
            return Result.Success("counter=$counter")
        }
    }

    /**
     * Narrow caller-owned adapter: existing generic repo + strict inner checkpoint codec.
     * Not a new storage engine. Throws on Result.Failure so repository sees invalid payload as invalid.
     */
    private class HostCheckpointSnapshotCodec : PocketSnapshotCodec<PocketHostCheckpoint> {
        override val format: String = "oncraft.authoritative-pocket-host.v1"
        override fun encode(value: PocketHostCheckpoint): String = when (val r = PocketHostCheckpointCodec.encode(value)) {
            is Result.Success -> r.value
            is Result.Failure -> throw IllegalArgumentException(r.error.message)
        }
        override fun decode(payload: String): PocketHostCheckpoint = when (val r = PocketHostCheckpointCodec.decode(payload)) {
            is Result.Success -> r.value
            is Result.Failure -> throw IllegalArgumentException(r.error.message)
        }
    }

    @Test
    fun `authoritative host checkpoint survives sqlite repository round trip`(@TempDir tempDir: Path) {
        val dbPath = tempDir.resolve("campaign-host.db")
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        val rejoined = mutableListOf<NetworkClient>()
        var db: WorldDatabase? = null
        var db2: WorldDatabase? = null
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            await("handshake/admission") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2") && host.connectedClientCount == 2
            }

            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            val alpha = CounterRuntime("runtime.alpha", 1, initial = 0, eventType = "alpha.step", scope = PocketEventScope.CAMPAIGN)
            val beta = CounterRuntime("runtime.beta", 2, initial = 100, eventType = "beta.local", scope = PocketEventScope.LOCAL_POCKET)
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, alpha).getOrThrow()
            host.attachPocketRuntime("pocket-b", beta).getOrThrow()

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("turn", mapOf("amount" to "1")), NetCommand("thrust", mapOf("amount" to "0.5")))).getOrThrow()
            await("both inputs queued") { host.poll(); clients.forEach { it.poll() }; host.pendingInputCount == 2 }
            host.tick().getOrThrow() // apply queued inputs (both realtime)
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow() // pause B AFTER input applied
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.tick().getOrThrow() // A steps, B one scheduled turn
            host.tick().getOrThrow() // A steps, B paused no turn

            val beforeA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val beforeB = host.pocketSnapshot("pocket-b")!!
            val posA = beforeA.players.single { it.playerId == "player-1" }
            val posB = beforeB.players.single { it.playerId == "player-2" }
            assertTrue(beforeA.tick > beforeB.tick)
            assertTrue(posA.x != 0.0 || posA.vx != 0.0)
            assertTrue(posB.x != 0.0 || posB.y != 0.0 || posB.vx != 0.0 || posB.vy != 0.0)

            val cp1 = host.captureCheckpoint().getOrThrow()
            assertEquals(PocketHostCheckpoint.VERSION_WITH_RUNTIMES, cp1.version)
            assertEquals(listOf("default", "pocket-b"), cp1.runtimeSnapshots.map { it.pocketId })
            assertEquals("counter=3", cp1.runtimeSnapshots.first { it.pocketId == "default" }.payload)
            assertEquals("counter=102", cp1.runtimeSnapshots.first { it.pocketId == "pocket-b" }.payload)

            val journalFirst = host.readCampaignEvents(1L, 200)
            val pocketJournalFirst = host.readPocketEvents("pocket-b", 1L, 200).getOrThrow()
            assertTrue(journalFirst.events.any { it.type == "alpha.step" && it.scope == PocketEventScope.CAMPAIGN })
            assertTrue(pocketJournalFirst.events.any { it.type == "beta.local" && it.scope == PocketEventScope.LOCAL_POCKET })
            assertTrue(journalFirst.events.none { it.scope == PocketEventScope.LOCAL_POCKET })

            // Aggregate campaign-root record in existing typed repo (single atomic row boundary).
            db = WorldDatabase.open(dbPath)
            val repo = TypedPocketWorldRepository(db!!, HostCheckpointSnapshotCodec())
            val worldId = PocketWorldId("campaign-root")
            val meta = PocketWorldMeta(worldId, "campaign", seed = cp1.seed, createdTick = cp1.hostTick, metadata = mapOf("kind" to "authoritative-host"))
            val ref1 = repo.createWithSnapshot(meta, cp1.hostTick, cp1)
            assertEquals(cp1.hostTick, ref1.tick)
            assertEquals("oncraft.authoritative-pocket-host.v1", ref1.format)

            // One more authoritative checkpoint later at exact tick.
            host.tick().getOrThrow() // A steps, B paused
            val cp2 = host.captureCheckpoint().getOrThrow()
            assertTrue(cp2.hostTick > cp1.hostTick)
            val ref2 = saveCurrent(host, repo, worldId).getOrThrow()
            val committedA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val committedB = host.pocketSnapshot("pocket-b")!!
            val journalBefore = host.readCampaignEvents(1L, 200)
            val pocketJournalBefore = host.readPocketEvents("pocket-b", 1L, 200).getOrThrow()
            assertEquals(cp2.hostTick, ref2.tick)
            assertEquals(listOf(ref1.tick, ref2.tick), repo.listSnapshots(worldId).map { it.tick })

            // Capture failure leaves latest record/payload unchanged.
            val latestBeforeFailure = db!!.getSnapshot(worldId.value, ref2.tick)!!
            alpha.failCapture = true
            val failedCapture = saveCurrent(host, repo, worldId)
            assertTrue(failedCapture is Result.Failure)
            alpha.failCapture = false
            val latestAfterFailure = db!!.getSnapshot(worldId.value, ref2.tick)!!
            assertEquals(latestBeforeFailure.payload, latestAfterFailure.payload)
            assertEquals(latestBeforeFailure.format, latestAfterFailure.format)
            assertEquals(listOf(ref1, ref2), repo.listSnapshots(worldId))

            // Invalid inner checkpoint prevalidated before transaction/write.
            val invalidInner = cp2.copy(version = 99)
            val badCodec = HostCheckpointSnapshotCodec()
            assertFailsWith<IllegalArgumentException> { badCodec.encode(invalidInner) }
            assertFailsWith<PocketWorldException> { repo.saveSnapshot(worldId, cp2.hostTick + 1, invalidInner) }
            val latestAfterInvalid = repo.latestSnapshot(worldId)!!
            assertEquals(ref2.tick, latestAfterInvalid.tick)
            assertEquals(ref2.payload, latestAfterInvalid.payload)

            host.close()
            db!!.close()

            // Fresh open/load.
            db2 = WorldDatabase.open(dbPath)
            val repo2 = TypedPocketWorldRepository(db2!!, HostCheckpointSnapshotCodec())
            val loadedMeta = repo2.world(worldId)
            assertNotNull(loadedMeta)
            assertEquals(cp1.seed, loadedMeta.seed)
            val latestRef = repo2.latestSnapshot(worldId)!!
            assertEquals(cp2.hostTick, latestRef.tick)
            assertEquals("oncraft.authoritative-pocket-host.v1", latestRef.format)
            assertEquals(cp2.hostTick, PocketHostCheckpointCodec.decode(latestRef.payload).getOrThrow().hostTick)
            val loadedCp = repo2.loadSnapshot(worldId, latestRef)
            assertEquals(cp2, loadedCp)
            assertEquals(cp2.hostTick, loadedCp.hostTick)
            assertEquals(cp2.seed, loadedCp.seed)
            assertEquals(cp2.pockets.map { it.policy }, loadedCp.pockets.map { it.policy })
            assertEquals(cp2.journal, loadedCp.journal)

            // Isolated corrupt campaign roots exercise the actual load-and-bind path, not a bypassed bind counter.
            val countingBad = CountingServerFactory()
            val badCases = listOf(
                Triple("bad-format", "other.format", latestRef.payload),
                Triple("bad-json", latestRef.format, "{not-json"),
                Triple("bad-tick", latestRef.format, latestRef.payload),
            )
            for ((id, format, payload) in badCases) {
                val badId = PocketWorldId(id)
                repo2.create(meta.copy(id = badId))
                db2!!.putSnapshot(WorldSnapshotRecord(badId.value, cp2.hostTick + 1, format, payload))
                val rejected = loadAndBind(repo2, badId, countingBad, emptyMap())
                assertTrue(rejected is Result.Failure, id)
                assertEquals(0, countingBad.bindCalls)
                val expected = when (id) {
                    "bad-format" -> PocketWorldErrorCode.SNAPSHOT_FORMAT_MISMATCH
                    "bad-json" -> PocketWorldErrorCode.INVALID_SNAPSHOT
                    else -> PocketWorldErrorCode.INVALID
                }
                assertEquals(expected, assertFailsWith<PocketWorldException> { loadLatest(repo2, badId) }.code)
            }
            assertEquals(latestRef, repo2.latestSnapshot(worldId))
            val restoredCp = loadLatest(repo2, worldId)

            val countingFactory = CountingServerFactory()
            val created = mutableListOf<CounterRuntime>()
            val missingFactory = mapOf<String, PocketRuntimeCheckpointFactory>(
                "runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                    CounterRuntime(snap.typeId, snap.schemaVersion, 0, "alpha.step", PocketEventScope.CAMPAIGN).also {
                        created += it
                        it.counter = snap.payload.removePrefix("counter=").toInt()
                    }.let { Result.Success(it) }
                }
                // runtime.beta missing
            )
            val missing = loadAndBind(repo2, worldId, countingFactory, missingFactory)
            assertTrue(missing is Result.Failure)
            assertEquals(0, countingFactory.bindCalls)
            assertTrue(created.isEmpty())

            val restoredAlpha = CounterRuntime("runtime.alpha", 1, 0, "alpha.step", PocketEventScope.CAMPAIGN)
            val restoredBeta = CounterRuntime("runtime.beta", 2, 0, "beta.local", PocketEventScope.LOCAL_POCKET)
            val factories = mapOf<String, PocketRuntimeCheckpointFactory>(
                "runtime.alpha" to PocketRuntimeCheckpointFactory { snap -> restoredAlpha.counter = snap.payload.removePrefix("counter=").toInt(); Result.Success(restoredAlpha) },
                "runtime.beta" to PocketRuntimeCheckpointFactory { snap -> restoredBeta.counter = snap.payload.removePrefix("counter=").toInt(); Result.Success(restoredBeta) },
            )
            restored = loadAndBind(repo2, worldId, PlaintextNetTransportFactory, factories).getOrThrow()
            val rh = restored!!
            assertEquals(restoredCp, rh.captureCheckpoint().getOrThrow())
            assertEquals(4, restoredAlpha.counter) // alpha stepped one more in cp2
            assertEquals(102, restoredBeta.counter)

            val afterA = rh.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val afterB = rh.pocketSnapshot("pocket-b")!!
            assertEquals(committedA.tick, afterA.tick)
            assertEquals(committedB.tick, afterB.tick)
            val posA2 = afterA.players.single { it.playerId == "player-1" }
            val posB2 = afterB.players.single { it.playerId == "player-2" }
            assertEquals(committedA.players.single(), posA2)
            assertEquals(committedB.players.single(), posB2)
            assertEquals(journalBefore, rh.readCampaignEvents(1L, 200))
            assertEquals(pocketJournalBefore, rh.readPocketEvents("pocket-b", 1L, 200).getOrThrow())

            val c1 = NetworkClient.connect("player-1", rh.port).getOrThrow(); rejoined += c1
            await("p1 rejoin") { c1.poll(); rh.poll(); c1.ready && rh.readyPlayerIds.contains("player-1") }
            val c2 = NetworkClient.connect("player-2", rh.port).getOrThrow(); rejoined += c2
            await("p2 rejoin") { c2.poll(); rh.poll(); c2.ready && rh.readyPlayerIds.contains("player-2") }
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, rh.playerLocation("player-1").pocketId)
            assertEquals("pocket-b", rh.playerLocation("player-2").pocketId)

            val nextSeq = rh.readCampaignEvents(1L, 200).nextSequence
            rh.requestPocketTurnStep("pocket-b").getOrThrow()
            rh.tick().getOrThrow() // A realtime + B scheduled
            assertEquals(5, restoredAlpha.counter)
            assertEquals(103, restoredBeta.counter)
            val newEvents = rh.readCampaignEvents(nextSeq, 200).events
            assertTrue(newEvents.any { it.eventId == "evt-runtime.alpha-${afterA.tick + 1}" && it.type == "alpha.step" })
            assertTrue(newEvents.none { it.scope == PocketEventScope.LOCAL_POCKET })
            val newPocketEvents = rh.readPocketEvents("pocket-b", nextSeq, 200).getOrThrow().events
            assertTrue(newPocketEvents.any { it.eventId == "evt-runtime.beta-${afterB.tick + 1}" && it.type == "beta.local" })
        } finally {
            clients.forEach { runCatching { it.close() } }
            rejoined.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
            runCatching { db2?.close() }
            runCatching { db?.close() }
        }
    }

    private fun saveCurrent(host: NetworkHost, repo: TypedPocketWorldRepository<PocketHostCheckpoint>, id: PocketWorldId): Result<PocketWorldSnapshotRef> =
        when (val checkpoint = host.captureCheckpoint()) {
            is Result.Failure -> checkpoint
            is Result.Success -> try {
                Result.Success(repo.saveSnapshot(id, checkpoint.value.hostTick, checkpoint.value))
            } catch (e: PocketWorldException) {
                Result.Failure(OnCraftError.ValidationError(e.message.orEmpty()))
            }
        }

    private fun loadLatest(repo: TypedPocketWorldRepository<PocketHostCheckpoint>, id: PocketWorldId): PocketHostCheckpoint {
        val ref = repo.latestSnapshot(id) ?: throw PocketWorldException(PocketWorldErrorCode.SNAPSHOT_NOT_FOUND, "No checkpoint")
        val cp = repo.loadSnapshot(id, ref)
        if (cp.hostTick != ref.tick || cp.seed != repo.world(id)?.seed) {
            throw PocketWorldException(PocketWorldErrorCode.INVALID, "Aggregate checkpoint tick or seed mismatch")
        }
        return cp
    }

    private fun loadAndBind(repo: TypedPocketWorldRepository<PocketHostCheckpoint>, id: PocketWorldId,
                            serverFactory: NetServerFactory, factories: Map<String, PocketRuntimeCheckpointFactory>): Result<NetworkHost> {
        val cp = try { loadLatest(repo,id) } catch (e: PocketWorldException) {
            return Result.Failure(OnCraftError.ValidationError(e.message.orEmpty()))
        }
        return NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = serverFactory,
            reconnectGraceTicks = 100, runtimeFactories = factories)
    }

    private fun await(message: String, timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(10L)
        }
        if (!condition()) error("Timed out waiting for: $message")
    }

    private fun <T> Result<T>.getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> error("Expected success but got ${error.message}")
    }
}
