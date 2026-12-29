package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PocketRuntimeCheckpointTcpTest {

    private class CountingServerFactory(private val delegate: NetServerFactory = PlaintextNetTransportFactory) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> = bind(InetAddress.getLoopbackAddress(),port,maxFrameBytes)
        override fun bind(address: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls += 1
            return delegate.bind(address, port, maxFrameBytes)
        }
    }

    private class NonCheckpointRuntime : PocketRuntime {
        var captureCalls: Int = 0
        override fun onPocketStep(context: PocketStepContext) {}
    }

    private class DeterministicCheckpointRuntime(
        override val checkpointTypeId: String,
        override val checkpointSchemaVersion: Int,
        initialCounter: Int = 0,
        private val eventType: String,
    ) : CheckpointablePocketRuntime {
        var counter: Int = initialCounter
        var captureCalls: Int = 0
        var closeCalls: Int = 0
        var failCapture: Boolean = false
        var throwOnCapture: Boolean = false
        var reentrantAttempted: Boolean = false
        var reentrantRejected: Boolean = false
        var hostRef: NetworkHost? = null

        override fun onPocketStep(context: PocketStepContext) {
            counter += 1
            context.stageEvent(PocketEventDraft("evt-$checkpointTypeId-${context.localTick}", eventType, "c=$counter", PocketEventScope.CAMPAIGN)).getOrThrow()
        }

        override fun captureCheckpointPayload(): Result<String> {
            captureCalls += 1
            if (throwOnCapture) throw IllegalStateException("boom")
            if (failCapture) return Result.Failure(OnCraftError.ValidationError("capture failed"))
            val host = hostRef
            if (host != null) {
                reentrantAttempted = true
                val res = host.captureCheckpoint()
                reentrantRejected = res is Result.Failure
            }
            return Result.Success("counter=$counter")
        }

        override fun close() {
            closeCalls += 1
        }
    }

    @Test
    fun `runtime checkpoint capture restore continues deterministic steps and preserves journal`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        val rejoined = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake") {
                clients.forEach { it.poll() }; host.poll(); clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            val alpha = DeterministicCheckpointRuntime("runtime.alpha", 1, initialCounter = 0, eventType = "alpha")
            val beta = DeterministicCheckpointRuntime("runtime.beta", 1, initialCounter = 100, eventType = "beta")
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, alpha).getOrThrow()
            host.attachPocketRuntime("pocket-b", beta).getOrThrow()

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            awaitCondition(message="both inputs queued") { host.poll(); clients.forEach { it.poll() }; host.pendingInputCount == 2 }
            host.tick().getOrThrow() // apply inputs
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            host.tick().getOrThrow() // A steps (realtime), B paused no turn
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.tick().getOrThrow() // A steps, B one turn step

            val beforeA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val beforeB = host.pocketSnapshot("pocket-b")!!
            val posA = beforeA.players.single { it.playerId == "player-1" }
            val posB = beforeB.players.single { it.playerId == "player-2" }
            val journalBefore = host.readCampaignEvents(1L, 100)
            assertTrue(journalBefore.events.isNotEmpty())

            // capture while connected (quiescent: no pending inputs/effects/turns/staging)
            val cp = host.captureCheckpoint().getOrThrow()
            assertEquals(PocketHostCheckpoint.VERSION_WITH_RUNTIMES, cp.version)
            assertEquals(listOf("default", "pocket-b"), cp.runtimeSnapshots.map { it.pocketId })
            assertEquals(listOf(beforeA.tick, beforeB.tick), cp.runtimeSnapshots.map { it.localTick })
            assertEquals("counter=3", cp.runtimeSnapshots[0].payload) // alpha stepped 3 times
            assertEquals("counter=102", cp.runtimeSnapshots[1].payload) // beta stepped twice

            val nextSeqBefore = journalBefore.nextSequence
            host.close()

            val restoredAlpha = DeterministicCheckpointRuntime("runtime.alpha", 1, initialCounter = 0, eventType = "alpha")
            val restoredBeta = DeterministicCheckpointRuntime("runtime.beta", 1, initialCounter = 0, eventType = "beta")
            val factories = mapOf<String, PocketRuntimeCheckpointFactory>(
                "runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                    restoredAlpha.counter = snap.payload.removePrefix("counter=").toInt()
                    Result.Success(restoredAlpha)
                },
                "runtime.beta" to PocketRuntimeCheckpointFactory { snap ->
                    restoredBeta.counter = snap.payload.removePrefix("counter=").toInt()
                    Result.Success(restoredBeta)
                },
            )

            restored = NetworkHost.bindFromCheckpoint(cp, port = 0, reconnectGraceTicks = 100, runtimeFactories = factories).getOrThrow()
            val rh = restored!!
            assertEquals(cp, rh.captureCheckpoint().getOrThrow())
            assertEquals(cp.hostTick, rh.hostTick)
            val afterA = rh.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val afterB = rh.pocketSnapshot("pocket-b")!!
            assertEquals(beforeA.tick, afterA.tick)
            assertEquals(beforeB.tick, afterB.tick)
            val posA2 = afterA.players.single { it.playerId == "player-1" }
            val posB2 = afterB.players.single { it.playerId == "player-2" }
            assertEquals(posA.x.toBits(), posA2.x.toBits())
            assertEquals(posA.y.toBits(), posA2.y.toBits())
            assertEquals(posB.x.toBits(), posB2.x.toBits())
            assertEquals(posB.y.toBits(), posB2.y.toBits())
            assertEquals(3, restoredAlpha.counter)
            assertEquals(102, restoredBeta.counter)

            // continue deterministic runtime steps; old journal sequence preserved
            val pageBefore = rh.readCampaignEvents(1L, 100)
            assertTrue(pageBefore.events.isNotEmpty())
            rh.requestPocketTurnStep("pocket-b").getOrThrow()
            rh.tick().getOrThrow()
            assertEquals(4, restoredAlpha.counter)
            assertEquals(103, restoredBeta.counter)
            val pageAfter = rh.readCampaignEvents(nextSeqBefore, 100)
            assertTrue(pageAfter.events.any { it.eventId == "evt-runtime.alpha-${afterA.tick + 1}" })
            assertTrue(pageAfter.events.any { it.eventId == "evt-runtime.beta-${afterB.tick + 1}" })

            // rejoin
            val c1 = NetworkClient.connect("player-1", rh.port).getOrThrow(); rejoined += c1
            awaitCondition(message = "p1 admitted") { c1.poll(); rh.poll(); c1.ready && rh.readyPlayerIds.contains("player-1") }
            val c2 = NetworkClient.connect("player-2", rh.port).getOrThrow(); rejoined += c2
            awaitCondition(message = "p2 admitted") { c2.poll(); rh.poll(); c2.ready && rh.readyPlayerIds.contains("player-2") }
        } finally {
            clients.forEach { runCatching { it.close() } }
            rejoined.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
        }
    }

    @Test
    fun `capture rejects unsupported runtime without calling checkpointable callbacks`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val ok = DeterministicCheckpointRuntime("runtime.alpha", 1, 0, "alpha")
        val bad = NonCheckpointRuntime()
        try {
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, ok).getOrThrow()
            host.registerPocket("pocket-b").getOrThrow()
            host.attachPocketRuntime("pocket-b", bad).getOrThrow()
            val res = host.captureCheckpoint()
            assertTrue(res is Result.Failure)
            assertEquals(0, ok.captureCalls)
        } finally {
            host.close()
        }
    }

    @Test
    fun `capture callback failure throw and reentrant guards do not mutate host`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val runtime = DeterministicCheckpointRuntime("runtime.alpha", 1, 5, "alpha")
        runtime.hostRef = host
        try {
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, runtime).getOrThrow()
            host.tick().getOrThrow()

            runtime.failCapture = true
            val before = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val failed = host.captureCheckpoint()
            assertTrue(failed is Result.Failure)
            assertEquals(before, host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID))

            runtime.failCapture = false
            runtime.throwOnCapture = true
            val thrown = host.captureCheckpoint()
            assertTrue(thrown is Result.Failure)
            assertEquals(before, host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID))

            runtime.throwOnCapture = false
            val ok = host.captureCheckpoint()
            assertTrue(ok is Result.Success)
            assertTrue(runtime.reentrantAttempted)
            assertTrue(runtime.reentrantRejected)
        } finally {
            host.close()
        }
    }

    @Test
    fun `restore rejects missing factory before bind or creation and cleans up on failures`() {
        val cp = PocketHostCheckpoint(
            version = PocketHostCheckpoint.VERSION_WITH_RUNTIMES,
            hostTick = 1L,
            seed = 1L,
            maxPlayers = 8,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = 0L,
            pockets = listOf(
                PocketCheckpointEntry("default", 1L, PocketTimePolicy.REALTIME, 0L, NetworkWorldState(1L, emptyList())),
                PocketCheckpointEntry("pocket-b", 0L, PocketTimePolicy.paused(), 0L, NetworkWorldState(0L, emptyList())),
            ).sortedBy { it.pocketId },
            locations = emptyList(),
            journal = JournalCheckpoint(1L, emptyList()),
            runtimeSnapshots = listOf(
                PocketRuntimeCheckpointSnapshot("default", 1L, "runtime.alpha", 1, "counter=1"),
                PocketRuntimeCheckpointSnapshot("pocket-b", 0L, "runtime.beta", 1, "counter=2"),
            ),
        )

        val created = mutableListOf<DeterministicCheckpointRuntime>()
        var alphaFactoryCalls = 0
        val factoriesMissingSecond = mapOf<String, PocketRuntimeCheckpointFactory>(
            "runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                alphaFactoryCalls += 1
                val r = DeterministicCheckpointRuntime(snap.typeId, snap.schemaVersion, 0, "alpha")
                created += r
                Result.Success(r)
            }
            // runtime.beta missing
        )
        val counting = CountingServerFactory()
        val missing = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = counting, runtimeFactories = factoriesMissingSecond)
        assertTrue(missing is Result.Failure)
        assertEquals(0, counting.bindCalls)
        assertEquals(0, alphaFactoryCalls) // preflight fails before any factory call
        assertTrue(created.isEmpty())

        // mismatch closes returned runtime
        val mismatchCreated = mutableListOf<DeterministicCheckpointRuntime>()
        val mismatchFactories = mapOf<String, PocketRuntimeCheckpointFactory>(
            "runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                val r = DeterministicCheckpointRuntime("wrong.type", snap.schemaVersion, 0, "alpha").also { mismatchCreated += it }
                Result.Success(r)
            },
            "runtime.beta" to PocketRuntimeCheckpointFactory { snap ->
                Result.Success(DeterministicCheckpointRuntime(snap.typeId, snap.schemaVersion, 0, "beta").also { mismatchCreated += it })
            },
        )
        val mismatch = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = CountingServerFactory(), runtimeFactories = mismatchFactories)
        assertTrue(mismatch is Result.Failure)
        assertEquals(1, mismatchCreated.size)
        assertEquals(1, mismatchCreated[0].closeCalls)

        // throw on second factory closes first created
        val throwCreated = mutableListOf<DeterministicCheckpointRuntime>()
        val throwFactories = mapOf<String, PocketRuntimeCheckpointFactory>(
            "runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                Result.Success(DeterministicCheckpointRuntime(snap.typeId, snap.schemaVersion, 0, "alpha").also { throwCreated += it })
            },
            "runtime.beta" to PocketRuntimeCheckpointFactory { _ -> error("boom") },
        )
        val thrown = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = CountingServerFactory(), runtimeFactories = throwFactories)
        assertTrue(thrown is Result.Failure)
        assertEquals(1, throwCreated.size)
        assertEquals(1, throwCreated[0].closeCalls)

        // duplicate instance returned
        val shared = DeterministicCheckpointRuntime("runtime.alpha", 1, 0, "alpha")
        val dupFactories = mapOf<String, PocketRuntimeCheckpointFactory>(
            "runtime.alpha" to PocketRuntimeCheckpointFactory { _ -> Result.Success(shared) },
            "runtime.beta" to PocketRuntimeCheckpointFactory { _ -> Result.Success(shared) },
        )
        val dup = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = CountingServerFactory(), runtimeFactories = dupFactories)
        assertTrue(dup is Result.Failure)
        assertEquals(1, shared.closeCalls)

        // failed server bind closes created runtimes exactly once
        val bindCreated = mutableListOf<DeterministicCheckpointRuntime>()
        val bindFactories = mapOf<String, PocketRuntimeCheckpointFactory>(
            "runtime.alpha" to PocketRuntimeCheckpointFactory { snap -> Result.Success(DeterministicCheckpointRuntime(snap.typeId, snap.schemaVersion, 0, "alpha").also { bindCreated += it }) },
            "runtime.beta" to PocketRuntimeCheckpointFactory { snap -> Result.Success(DeterministicCheckpointRuntime(snap.typeId, snap.schemaVersion, 0, "beta").also { bindCreated += it }) },
        )
        val failingServer = object : NetServerFactory {
            override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> = bind(InetAddress.getLoopbackAddress(),port,maxFrameBytes)
        override fun bind(address: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
                return Result.Failure(OnCraftError.ValidationError("bind failed"))
            }
        }
        val bindFail = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = failingServer, runtimeFactories = bindFactories)
        assertTrue(bindFail is Result.Failure)
        assertEquals(2, bindCreated.size)
        assertTrue(bindCreated.all { it.closeCalls == 1 })
    }

    @Test
    fun `successful restore transfers ownership and v1 restore still works`() {
        // v1 existing behavior
        val v1 = PocketHostCheckpoint(
            version = PocketHostCheckpoint.VERSION,
            hostTick = 1L,
            seed = 1L,
            maxPlayers = 8,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = 0L,
            pockets = listOf(PocketCheckpointEntry("default", 1L, PocketTimePolicy.REALTIME, 0L, NetworkWorldState(1L, emptyList()))),
            locations = emptyList(),
            journal = JournalCheckpoint(1L, emptyList()),
        )
        val restoredV1 = NetworkHost.bindFromCheckpoint(v1, port = 0).getOrThrow()
        restoredV1.close()

        // successful restore ownership transfer: close called by host detach/close, not by restore path
        val cp = PocketHostCheckpoint(
            version = PocketHostCheckpoint.VERSION_WITH_RUNTIMES,
            hostTick = 1L,
            seed = 1L,
            maxPlayers = 8,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = 0L,
            pockets = listOf(PocketCheckpointEntry("default", 1L, PocketTimePolicy.REALTIME, 0L, NetworkWorldState(1L, emptyList()))),
            locations = emptyList(),
            journal = JournalCheckpoint(1L, emptyList()),
            runtimeSnapshots = listOf(PocketRuntimeCheckpointSnapshot("default", 1L, "runtime.alpha", 1, "counter=9")),
        )
        val runtime = DeterministicCheckpointRuntime("runtime.alpha", 1, 0, "alpha")
        val host = NetworkHost.bindFromCheckpoint(
            cp,
            port = 0,
            runtimeFactories = mapOf("runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                runtime.counter = snap.payload.removePrefix("counter=").toInt()
                Result.Success(runtime)
            }),
        ).getOrThrow()
        assertEquals(9, runtime.counter)
        assertEquals(0, runtime.closeCalls)
        assertTrue(host.detachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID))
        assertEquals(1, runtime.closeCalls)
        host.close()
        assertEquals(1, runtime.closeCalls) // no double close
    }

    @Test
    fun `throwing metadata and bind callbacks fail closed and release fresh resources`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        class ThrowingMetadata : CheckpointablePocketRuntime {
            var fail = false
            var closeCalls = 0
            override val checkpointTypeId: String get() = if (fail) error("metadata") else "runtime.test"
            override val checkpointSchemaVersion = 1
            override fun captureCheckpointPayload(): Result<String> = Result.Success("state")
            override fun onPocketStep(context: PocketStepContext) {}
            override fun close() { closeCalls++ }
        }
        val original = ThrowingMetadata()
        val cp: PocketHostCheckpoint
        try {
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, original).getOrThrow()
            val before = host.worldSnapshot()
            original.fail = true
            assertTrue(host.captureCheckpoint() is Result.Failure)
            assertEquals(before, host.worldSnapshot())
            original.fail = false
            cp = host.captureCheckpoint().getOrThrow()
        } finally { host.close() }
        assertEquals(1, original.closeCalls)
        val broken = ThrowingMetadata().also { it.fail = true }
        val counting = CountingServerFactory()
        assertTrue(NetworkHost.bindFromCheckpoint(cp, port=0, serverFactory=counting,
            runtimeFactories=mapOf("runtime.test" to PocketRuntimeCheckpointFactory { Result.Success(broken) })) is Result.Failure)
        assertEquals(0, counting.bindCalls)
        assertEquals(1, broken.closeCalls)
        val fresh = ThrowingMetadata()
        val throwingBind = NetServerFactory { _, _ -> error("bind callback") }
        assertTrue(NetworkHost.bindFromCheckpoint(cp, port=0, serverFactory=throwingBind,
            runtimeFactories=mapOf("runtime.test" to PocketRuntimeCheckpointFactory { Result.Success(fresh) })) is Result.Failure)
        assertEquals(1, fresh.closeCalls)
    }
}
