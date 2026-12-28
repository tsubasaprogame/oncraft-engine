package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.NetChecksum
import org.oncraft.net.PocketEventsScope
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocketEventsTcpTest {

    private class StagingRuntime(
        private val onStep: (PocketStepContext) -> Unit = {},
    ) : PocketRuntime {
        override fun onPocketStep(context: PocketStepContext) = onStep(context)
    }

    @Test
    fun `current pocket and campaign reads are scoped and transition-safe`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        val a = StagingRuntime { ctx ->
            ctx.stageEvent(PocketEventDraft("a-${ctx.localTick}", "a.local", "A", PocketEventScope.LOCAL_POCKET)).getOrThrow()
            ctx.stageEvent(PocketEventDraft("ac-${ctx.localTick}", "a.campaign", "AC", PocketEventScope.CAMPAIGN)).getOrThrow()
        }
        val b = StagingRuntime { ctx ->
            ctx.stageEvent(PocketEventDraft("b-${ctx.localTick}", "b.local", "B", PocketEventScope.LOCAL_POCKET)).getOrThrow()
        }
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll(); clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, a).getOrThrow()
            host.attachPocketRuntime("pocket-b", b).getOrThrow()

            host.tick().getOrThrow()

            // Client B requests CURRENT_POCKET: sees B local + campaign, not A local.
            clients[1].requestPocketEvents(requestId = 1L, cursor = 1L, limit = 32, scope = PocketEventsScope.CURRENT_POCKET).getOrThrow()
            awaitCondition(message = "B page missing") { host.poll(); clients[1].poll(); clients[1].latestPocketEventsPage?.requestId == 1L }
            val bPage = clients[1].latestPocketEventsPage!!
            assertEquals("pocket-b", bPage.pocketId)
            assertNotNull(bPage.pocketGeneration)
            assertTrue(bPage.events.any { it.eventId == "b-1" && it.sourcePocketId == "pocket-b" })
            assertTrue(bPage.events.any { it.eventId == "ac-1" && it.scope == "CAMPAIGN" })
            assertTrue(bPage.events.none { it.eventId == "a-1" })

            // Client A requests CAMPAIGN: only campaign entries.
            clients[0].requestPocketEvents(requestId = 2L, cursor = 1L, limit = 32, scope = PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message = "A campaign page missing") { host.poll(); clients[0].poll(); clients[0].latestPocketEventsPage?.requestId == 2L }
            val aCampaign = clients[0].latestPocketEventsPage!!
            assertNull(aCampaign.pocketId)
            assertTrue(aCampaign.events.all { it.scope == "CAMPAIGN" })
            assertTrue(aCampaign.events.any { it.eventId == "ac-1" })

            // Transition B -> A (default), publish again, no old pocket leakage.
            host.movePlayerToPocket("player-2", PlayerLocationRegistry.DEFAULT_POCKET_ID).getOrThrow()
            host.tick().getOrThrow()
            clients[1].requestPocketEvents(requestId = 3L, cursor = bPage.nextSequence, limit = 32, scope = PocketEventsScope.CURRENT_POCKET).getOrThrow()
            awaitCondition(message = "B moved page missing") { host.poll(); clients[1].poll(); clients[1].latestPocketEventsPage?.requestId == 3L }
            val moved = clients[1].latestPocketEventsPage!!
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, moved.pocketId)
            assertTrue(moved.events.none { it.sourcePocketId == "pocket-b" && it.scope == "LOCAL_POCKET" })

            // Move B back and verify authoritative pocket identity.
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.tick().getOrThrow()
            clients[1].requestPocketEvents(requestId = 4L, cursor = moved.nextSequence, limit = 32, scope = PocketEventsScope.CURRENT_POCKET).getOrThrow()
            awaitCondition(message = "B back page missing") { host.poll(); clients[1].poll(); clients[1].latestPocketEventsPage?.requestId == 4L }
            val back = clients[1].latestPocketEventsPage!!
            assertEquals("pocket-b", back.pocketId)
            assertTrue((back.pocketGeneration ?: -1L) > (moved.pocketGeneration ?: 0L))
            assertTrue((moved.pocketGeneration ?: -1L) > (bPage.pocketGeneration ?: 0L))
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `spectator campaign-only reconnect gap and request validation`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 10).getOrThrow()
        val a = StagingRuntime { ctx ->
            ctx.stageEvent(PocketEventDraft("ac-${ctx.localTick}", "campaign", "C", PocketEventScope.CAMPAIGN)).getOrThrow()
        }
        val spectator = NetworkClient.connect("viewer-1", host.port, spectator = true).getOrThrow()
        var client = NetworkClient.connect("player-1", host.port).getOrThrow()
        var reconnected: NetworkClient? = null
        try {
            awaitCondition(message = "handshake did not complete") {
                spectator.poll(); client.poll(); host.poll(); spectator.ready && client.ready
            }
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, a).getOrThrow()
            host.tick().getOrThrow()

            spectator.requestPocketEvents(1L, 1L, 32, PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message = "spectator campaign page missing") { host.poll(); spectator.poll(); spectator.latestPocketEventsPage?.requestId == 1L }
            assertTrue(spectator.latestPocketEventsPage!!.events.all { it.scope == "CAMPAIGN" })

            spectator.requestPocketEvents(2L, 1L, 32, PocketEventsScope.CURRENT_POCKET).getOrThrow()
            awaitCondition(message = "spectator denied page missing") { host.poll(); spectator.poll(); spectator.latestPocketEventsPage?.requestId == 2L }
            val denied = spectator.latestPocketEventsPage!!
            assertTrue(denied.denied)
            assertTrue(denied.events.isEmpty())
            assertNull(denied.pocketId)
            assertNull(denied.pocketGeneration)
            assertTrue(spectator.ready && !spectator.closed)

            // Client requests, then reconnects with explicit last cursor.
            client.requestPocketEvents(10L, 1L, 1, PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message = "client page missing") { host.poll(); client.poll(); client.latestPocketEventsPage?.requestId == 10L }
            val first = client.latestPocketEventsPage!!
            val lastApplied = first.events.last().sequence
            client.disconnect("reconnect")
            awaitCondition(message = "disconnect not observed") { host.poll(); host.disconnectedPlayerIds.contains("player-1") }
            reconnected = NetworkClient.connect("player-1", host.port).getOrThrow()
            val rc = reconnected!!
            awaitCondition(message = "reconnect not ready") { rc.poll(); host.poll(); rc.ready && host.readyPlayerIds.contains("player-1") }

            // Force retention gap.
            repeat(300) { host.tick().getOrThrow() }
            rc.requestPocketEvents(11L, lastApplied + 1L, 32, PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message = "gap page missing") { host.poll(); rc.poll(); rc.latestPocketEventsPage?.requestId == 11L }
            val gap = rc.latestPocketEventsPage!!
            assertTrue(gap.gap)
            assertTrue((gap.oldestRetainedSequence ?: 0L) > lastApplied + 1L)

            // Invalid/oversize request is rejected locally.
            assertTrue(rc.requestPocketEvents(11L,1L,1,PocketEventsScope.CAMPAIGN) is org.oncraft.core.errors.Result.Failure)
            val bad = rc.requestPocketEvents(12L, 0L, 99, PocketEventsScope.CAMPAIGN)
            assertTrue(bad is org.oncraft.core.errors.Result.Failure)
        } finally {
            runCatching { reconnected?.close() }
            runCatching { spectator.close() }
            runCatching { client.close() }
            host.close()
        }
    }
    @Test
    fun automaticReconnectClearsPendingAndResumesExplicitCursor() {
        val host=NetworkHost.bind(port=0,reconnectGraceTicks=200).getOrThrow()
        val client=NetworkClient.connect(playerId="player-1",port=host.port,reconnect=ReconnectPolicy(initialDelayMillis=5,maxDelayMillis=20,connectTimeoutMillis=500)).getOrThrow()
        try {
            awaitCondition(message="ready"){client.poll();host.poll();client.ready&&host.readyPlayerIds==listOf("player-1")}
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID,StagingRuntime{ctx->
                ctx.stageEvent(PocketEventDraft("campaign-"+ctx.localTick,"campaign","C",PocketEventScope.CAMPAIGN)).getOrThrow()
            }).getOrThrow()
            host.tick().getOrThrow()
            client.requestPocketEvents(1,1,1,PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message="first"){host.poll();client.poll();client.latestPocketEventsPage?.requestId==1L}
            val cursor=client.latestPocketEventsPage!!.nextSequence
            client.requestPocketEvents(2,cursor,32,PocketEventsScope.CAMPAIGN).getOrThrow()
            assertNull(client.latestPocketEventsPage)
            assertEquals(2L,client.pendingPocketEventsRequestId)
            val oldEpoch=client.connectionEpoch
            client.simulateTransportFailure()
            assertNull(client.pendingPocketEventsRequestId)
            assertNull(client.latestPocketEventsPage)
            awaitCondition(message="disconnected"){host.poll();host.disconnectedPlayerIds.contains("player-1")}
            awaitCondition(message="reconnected"){client.poll();host.poll();client.ready&&client.connectionEpoch>oldEpoch&&host.readyPlayerIds==listOf("player-1")}
            assertNull(client.latestPocketEventsPage)
            host.tick().getOrThrow()
            client.requestPocketEvents(1,cursor,32,PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message="resume page"){host.poll();client.poll();client.latestPocketEventsPage?.requestId==1L}
            assertEquals(listOf("campaign-2"),client.latestPocketEventsPage!!.events.map{it.eventId})
        } finally {client.close();host.close()}
    }

    @Test
    fun pageRequestFloodClosesOnlyFloodingPeer() {
        val host=NetworkHost.bind(port=0).getOrThrow()
        val healthy=NetworkClient.connect("healthy",host.port).getOrThrow()
        val transport=TcpNetTransport.connect(port=host.port).getOrThrow()
        val raw=org.oncraft.net.NetSession(transport,org.oncraft.net.NetRole.CLIENT,"flood")
        try {
            raw.connect().getOrThrow()
            var rawReady=false
            awaitCondition(message="both clients ready"){
                host.poll();healthy.poll()
                val event=raw.receive().getOrThrow()
                if(event is org.oncraft.net.NetEvent.Connected){raw.sendReady().getOrThrow();rawReady=true}
                rawReady&&healthy.ready&&host.readyPlayerIds.containsAll(listOf("healthy","flood"))
            }
            repeat(24){raw.send(org.oncraft.net.PocketEventsRequest((it+1).toLong(),1,32,PocketEventsScope.CAMPAIGN)).getOrThrow()}
            assertTrue(transport.awaitFlushed(1000))
            awaitCondition(message="page flood rejected"){host.poll();healthy.poll();host.rejections.any{it.code==org.oncraft.net.NetErrorCode.RATE_LIMITED&&it.playerId=="flood"}}
            assertEquals(listOf("healthy"),host.readyPlayerIds)
            healthy.requestPocketEvents(1,1,1,PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message="healthy still receives"){host.poll();healthy.poll();healthy.latestPocketEventsPage?.requestId==1L}
        } finally {raw.close();healthy.close();host.close()}
    }
}