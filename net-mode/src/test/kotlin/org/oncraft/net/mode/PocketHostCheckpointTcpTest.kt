package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.PocketEventsScope
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PocketHostCheckpointTcpTest {

    private class StagingRuntime(
        private val onStep: (PocketStepContext) -> Unit = {},
    ) : PocketRuntime {
        override fun onPocketStep(context: PocketStepContext) = onStep(context)
    }

    private class CountingServerFactory(private val delegate: NetServerFactory = PlaintextNetTransportFactory) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port:Int,maxFrameBytes:Int):Result<FramedServer>{bindCalls++;return delegate.bind(port,maxFrameBytes)}
        override fun bind(bindAddress: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls += 1
            return delegate.bind(bindAddress, port, maxFrameBytes)
        }
    }

    @Test
    fun `checkpoint restores host world journal roster and replay over real tcp`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        val rejoined = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            // Both real clients submit a distinct command before any pocket is paused.
            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("turn", mapOf("amount" to "1")),NetCommand("thrust",mapOf("amount" to "0.5")))).getOrThrow()
            awaitCondition(message = "both inputs queued"){host.poll(); clients.forEach{it.poll()};host.pendingInputCount==2}
            host.tick().getOrThrow()
            host.tick().getOrThrow()
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()

            val runtime = StagingRuntime { ctx ->
                ctx.stageEvent(PocketEventDraft("evt-${ctx.localTick}", "camp", "payload", PocketEventScope.CAMPAIGN)).getOrThrow()
                ctx.stageEvent(PocketEventDraft("local-"+ctx.localTick, "local", "private pocket A", PocketEventScope.LOCAL_POCKET)).getOrThrow()
            }
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, runtime).getOrThrow()
            host.tick().getOrThrow() // commits event
            assertTrue(host.detachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID))

            val beforeA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val beforeB = host.pocketSnapshot("pocket-b")!!
            val posA = beforeA.players.single { it.playerId == "player-1" }
            val posB = beforeB.players.single { it.playerId == "player-2" }
            val journalBefore = host.readCampaignEvents(1L, 100)
            assertTrue(journalBefore.events.isNotEmpty())
            val nextSeqBefore = journalBefore.nextSequence
            val hostTickBefore = host.hostTick
            assertTrue(beforeB.tick < hostTickBefore)

            // Refuse while attached.
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, StagingRuntime()).getOrThrow()
            assertTrue(host.captureCheckpoint() is Result.Failure)
            assertTrue(host.detachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID))

            // Capture the committed tick while both clients are still connected.
            val checkpoint = host.captureCheckpoint().getOrThrow()
            assertEquals(hostTickBefore, checkpoint.hostTick)
            assertEquals(nextSeqBefore, checkpoint.journal.nextSequence)
            assertEquals(beforeA,host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID))
            assertEquals(beforeB,host.pocketSnapshot("pocket-b"))
            assertEquals(listOf("player-1","player-2"),host.readyPlayerIds)
            assertTrue(checkpoint.pockets.flatMap{it.world.players}.any { it.x!=0.0 || it.y!=0.0 || it.vx!=0.0 || it.vy!=0.0 })
            val saved=PocketHostCheckpointCodec.decode(PocketHostCheckpointCodec.encode(checkpoint).getOrThrow()).getOrThrow()
            assertEquals(checkpoint,saved)
            host.close()

            // Invalid checkpoint rejected before listener bind.
            val counting = CountingServerFactory()
            val bad = checkpoint.copy(maxPlayers = 0)
            val badResult = NetworkHost.bindFromCheckpoint(bad, port = 0, serverFactory = counting)
            assertTrue(badResult is Result.Failure)
            assertEquals(0, counting.bindCalls)

            // Fresh restore.
            restored = NetworkHost.bindFromCheckpoint(saved, port = 0, reconnectGraceTicks = 2).getOrThrow()
            val rh = restored!!
            assertEquals(hostTickBefore, rh.hostTick)
            assertEquals(listOf("player-1", "player-2"), rh.reservedSavedPlayerIds)
            assertEquals(saved,rh.captureCheckpoint().getOrThrow())

            // Preserved state.
            val afterA = rh.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val afterB = rh.pocketSnapshot("pocket-b")!!
            val posA2 = afterA.players.single { it.playerId == "player-1" }
            val posB2 = afterB.players.single { it.playerId == "player-2" }
            assertEquals(beforeA.tick, afterA.tick)
            assertEquals(beforeB.tick, afterB.tick)
            assertEquals(posA.x.toBits(), posA2.x.toBits())
            assertEquals(posA.y.toBits(), posA2.y.toBits())
            assertEquals(posA.vx.toBits(), posA2.vx.toBits())
            assertEquals(posA.vy.toBits(), posA2.vy.toBits())
            assertEquals(posA.heading.toBits(), posA2.heading.toBits())
            assertEquals(posB.x.toBits(), posB2.x.toBits())
            assertEquals(posB.y.toBits(), posB2.y.toBits())
            assertEquals(posB.heading.toBits(), posB2.heading.toBits())

            // Prior journal visible over TCP read path on fresh host.
            val observer = NetworkClient.connect("observer", rh.port, spectator = true).getOrThrow()
            rejoined += observer
            awaitCondition(message = "observer not ready") { observer.poll(); rh.poll(); observer.ready }
            observer.requestPocketEvents(1L, 1L, 32, PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message = "campaign page missing") { observer.poll(); rh.poll(); observer.latestPocketEventsPage != null }
            val page = observer.latestPocketEventsPage!!
            assertTrue(page.events.any { it.eventId.startsWith("evt-") })
            assertEquals(nextSeqBefore, page.nextSequence)
            assertTrue(page.events.none { it.eventId.startsWith("local-") })

            // Spectator same ID does not consume reservation.
            val specSame = NetworkClient.connect("player-1", rh.port, spectator = true).getOrThrow()
            rejoined += specSame
            awaitCondition(message = "spectator same id not ready") { specSame.poll(); rh.poll(); specSame.ready }
            assertTrue(rh.reservedSavedPlayerIds.contains("player-1"))

            // Rejoin player-1 (reserved consumed).
            val c1 = NetworkClient.connect("player-1", rh.port).getOrThrow()
            rejoined += c1
            awaitCondition(message = "player-1 not rejoined") { c1.poll(); rh.poll(); c1.ready && "player-1" !in rh.reservedSavedPlayerIds }
            assertFalse(rh.reservedSavedPlayerIds.contains("player-1"))
            assertTrue(rh.reservedSavedPlayerIds.contains("player-2"))

            // Host advances; paused pocket B stays exact until rejoin.
            repeat(5) {rh.tick().getOrThrow()}
            assertTrue(rh.hostTick > hostTickBefore+2)
            val bWhilePaused = rh.pocketSnapshot("pocket-b")!!
            val posBPaused = bWhilePaused.players.single { it.playerId == "player-2" }
            assertEquals(beforeB.tick, bWhilePaused.tick)
            assertEquals(posB.x.toBits(), posBPaused.x.toBits())
            assertEquals(posB.y.toBits(), posBPaused.y.toBits())

            // Rejoin player-2 later after grace window passed; reservation preserved it.
            val c2 = NetworkClient.connect("player-2", rh.port).getOrThrow()
            rejoined += c2
            awaitCondition(message = "player-2 not rejoined") { c2.poll(); rh.poll(); c2.ready && "player-2" !in rh.reservedSavedPlayerIds }
            assertFalse(rh.reservedSavedPlayerIds.contains("player-2"))
            val bAfterRejoin = rh.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertEquals(posB.x.toBits(), bAfterRejoin.x.toBits())
            assertEquals(posB.y.toBits(), bAfterRejoin.y.toBits())
            c1.requestPocketEvents(1L,1L,32,PocketEventsScope.CURRENT_POCKET).getOrThrow()
            c2.requestPocketEvents(1L,1L,32,PocketEventsScope.CURRENT_POCKET).getOrThrow()
            awaitCondition(message="scoped pages after restart"){rh.poll();c1.poll();c2.poll();c1.latestPocketEventsPage!=null&&c2.latestPocketEventsPage!=null}
            assertTrue(c1.latestPocketEventsPage!!.events.any{it.eventId.startsWith("local-")})
            assertTrue(c2.latestPocketEventsPage!!.events.none{it.eventId.startsWith("local-")})
            val afterRuntime=StagingRuntime { ctx -> ctx.stageEvent(PocketEventDraft("after-restart", "camp", "", PocketEventScope.CAMPAIGN)).getOrThrow() }
            rh.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID,afterRuntime).getOrThrow()
            rh.tick().getOrThrow()
            assertEquals(nextSeqBefore,rh.readCampaignEvents(nextSeqBefore,32).events.single().sequence)
            assertTrue(rh.detachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID))
        } finally {
            clients.forEach { runCatching { it.close() } }
            rejoined.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
        }
    }

    @Test
    fun `capture refusals and reserved roster capacity removal`() {
        val host = NetworkHost.bind(port = 0, maxPlayers = 2, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        var third: NetworkClient? = null
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake") {
                clients.forEach { it.poll() }; host.poll(); clients.all { it.ready }
            }

            // refusal: pending input (queued, no tick)
            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            awaitCondition(message = "input pending") { host.poll(); host.pendingInputCount > 0 }
            val before = host.worldSnapshot()
            val refusedPending = host.captureCheckpoint()
            assertTrue(refusedPending is Result.Failure)
            assertEquals(before, host.worldSnapshot())

            // clear pending by ticking
            host.tick().getOrThrow()

            // refusal: pending turn step
            host.registerPocket("pocket-b").getOrThrow()
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            val refusedTurn = host.captureCheckpoint()
            assertTrue(refusedTurn is Result.Failure)
            host.tick().getOrThrow() // consume turn

            // Fresh save is possible during live connections, after committed tick.
            val cp = host.captureCheckpoint().getOrThrow()
            host.close()

            // restore and test capacity + explicit removal
            restored = NetworkHost.bindFromCheckpoint(cp, port = 0, reconnectGraceTicks = 100).getOrThrow()
            val rh = restored!!
            assertEquals(listOf("player-1", "player-2"), rh.reservedSavedPlayerIds)

            // capacity includes reserved roster (maxPlayers=2)
            third = NetworkClient.connect("player-3", rh.port).getOrThrow()
            val t = third!!
            // player-3 should not become ready because world is full (reserved slots count)
            awaitCondition(message="reserved players enforce capacity"){t.poll();rh.poll();rh.rejections.any { it.message.contains("World is full") }}
            assertEquals(2,rh.playerCount)
            assertFalse(rh.readyPlayerIds.contains("player-3"))
            assertEquals(listOf("player-1","player-2"),rh.reservedSavedPlayerIds)
            t.close()

            // Spectator shares reserved ID but cannot claim or block safe owner-side release.
            val observer=NetworkClient.connect("player-2",rh.port,spectator=true).getOrThrow()
            try {
                awaitCondition(message="spectator ready"){observer.poll();rh.poll();observer.ready}
                assertTrue(rh.reservedSavedPlayerIds.contains("player-2"))
                assertTrue(rh.releaseReservedSavedPlayer("player-2").getOrThrow())
            } finally {observer.close()}
            assertEquals(listOf("player-1"), rh.reservedSavedPlayerIds)
            val c3 = NetworkClient.connect("player-3", rh.port).getOrThrow()
            awaitCondition(message = "player-3 admitted after removal") { c3.poll(); rh.poll(); c3.ready }
            c3.close()
        } finally {
            runCatching { third?.close() }
            clients.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
        }
    }

    @Test
    fun unsupportedDirectorAndRuntimeCallbackFailClosed() {
        val director=DirectorControl(
            registry=CapabilityRegistry(mapOf("test-only" to org.oncraft.uicontrol.Principal("director-test",org.oncraft.uicontrol.UiRole.DIRECTOR))),
            sink={_,_->}
        )
        NetworkHost.bind(port=0,director=director).getOrThrow().use { host ->
            val tick=host.hostTick
            assertTrue(host.captureCheckpoint() is Result.Failure)
            assertEquals(tick,host.hostTick)
        }
        NetworkHost.bind(port=0).getOrThrow().use { host ->
            var checked=false
            val runtime=StagingRuntime {
                checked=host.captureCheckpoint() is Result.Failure
                assertTrue(host.releaseReservedSavedPlayer("player-1") is Result.Failure)
            }
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID,runtime).getOrThrow()
            host.tick().getOrThrow()
            assertTrue(checked)
            assertTrue(host.detachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID))
            assertTrue(host.captureCheckpoint() is Result.Success)
        }
    }

    @Test
    fun restoreDetachesCallerOwnedCollectionsAndPreservesLocationHighWater() {
        val state=NetworkWorldState(1L,listOf(PlayerWorldState("a",0.125,0.0,0.0,0.0,0.0)))
        val locations=mutableListOf(PlayerLocation("a","default",0L))
        val pockets=mutableListOf(PocketCheckpointEntry("default",1L,PocketTimePolicy.REALTIME,0L,state))
        val checkpoint=PocketHostCheckpoint(hostTick=2,seed=5,maxPlayers=2,registryGeneration=99,
            pockets=pockets,locations=locations,journal=JournalCheckpoint(1,emptyList()))
        NetworkHost.bindFromCheckpoint(checkpoint,port=0).getOrThrow().use { host ->
            pockets.clear();locations.clear()
            assertEquals(listOf("a"),host.reservedSavedPlayerIds)
            assertEquals(99L,host.captureCheckpoint().getOrThrow().registryGeneration)
            val client=NetworkClient.connect("a",host.port).getOrThrow()
            try {
                awaitCondition(message="saved player admitted"){client.poll();host.poll();client.ready&&host.reservedSavedPlayerIds.isEmpty()}
                host.registerPocket("new pocket").getOrThrow()
                assertEquals(100L,host.movePlayerToPocket("a","new pocket").getOrThrow().generation)
            }finally{client.close()}
        }
    }

    private fun <T> Result<T>.getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> error("Expected success but got ${error.message}")
    }
}
