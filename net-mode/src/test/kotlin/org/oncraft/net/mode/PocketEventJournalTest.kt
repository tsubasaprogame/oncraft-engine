package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PocketEventJournalTest {

    private class StagingRuntime(
        private val onStep: (PocketStepContext) -> Unit = {},
    ) : PocketRuntime {
        override fun onPocketStep(context: PocketStepContext) = onStep(context)
    }

    @Test
    fun `scheduled step commits staged events with pocket and global visibility`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var stale: PocketStepContext? = null
        val a = StagingRuntime { ctx ->
            assertTrue(ctx.canStageEvents());stale=ctx.copy()
            ctx.stageEvent(PocketEventDraft("evt-a-${ctx.localTick}", "a.step", "A", PocketEventScope.LOCAL_POCKET)).getOrThrow()
        }
        val b = StagingRuntime { ctx ->
            assertFalse(stale!!.canStageEvents()); assertTrue(stale!!.stageEvent(PocketEventDraft("stale","stale")) is Result.Failure)
            assertTrue(ctx.stageEvent(PocketEventDraft("evt-a-${ctx.hostTick}","dup")) is Result.Failure)
            ctx.stageEvent(PocketEventDraft("evt-b-${ctx.localTick}", "b.step", "B", PocketEventScope.CAMPAIGN)).getOrThrow()
        }
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, a).getOrThrow()
            host.attachPocketRuntime("pocket-b", b).getOrThrow()

            host.tick().getOrThrow() // both scheduled
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            host.tick().getOrThrow() // A only

            var global = host.readCampaignEvents(cursor = 1L, limit = 10)
            assertFalse(global.gap)
            assertEquals(listOf("evt-b-1"), global.events.map { it.eventId })
            assertEquals(listOf(1L), global.events.map { it.hostTick })
            assertTrue(global.events.first { it.eventId == "evt-b-1" }.scope == PocketEventScope.CAMPAIGN)

            val pocketB = host.readPocketEvents("pocket-b", cursor = 1L, limit = 10).getOrThrow()
            assertEquals(listOf("evt-b-1"), pocketB.events.map { it.eventId }) // campaign sourced from B is visible in B; A local not visible

            val pocketA = host.readPocketEvents(PlayerLocationRegistry.DEFAULT_POCKET_ID, cursor = 1L, limit = 10).getOrThrow()
            assertEquals(listOf("evt-a-1", "evt-b-1", "evt-a-2"), pocketA.events.map { it.eventId }) // includes campaign event

            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.tick().getOrThrow() // A + one scheduled B turn
            global = host.readCampaignEvents(cursor = global.nextSequence, limit = 10)
            assertEquals(listOf("evt-b-2"), global.events.map { it.eventId })
            assertEquals(listOf(3L), global.events.map { it.hostTick })
            assertEquals(listOf(2L), global.events.map { it.localTick })
            assertTrue(host.readPocketEvents("unknown") is Result.Failure)
            assertFalse(stale!!.canStageEvents())
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `failed staged step discards events and journal enforces bounds and cursor gap`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var failB = false
        val a = StagingRuntime { ctx ->
            ctx.stageEvent(PocketEventDraft("evt-a-${ctx.localTick}", "a.step", "", PocketEventScope.LOCAL_POCKET)).getOrThrow()
        }
        val b = StagingRuntime { ctx ->
            val res = ctx.stageEvent(PocketEventDraft("evt-b-${ctx.localTick}", "b.step", "", PocketEventScope.LOCAL_POCKET))
            assertTrue(res is Result.Success)
            // invalid/duplicate in same batch
            val dup = ctx.stageEvent(PocketEventDraft("evt-b-${ctx.localTick}", "b.dup", "", PocketEventScope.LOCAL_POCKET))
            assertTrue(dup is Result.Failure)
            val bad = ctx.stageEvent(PocketEventDraft("", "bad", "", PocketEventScope.LOCAL_POCKET))
            assertTrue(bad is Result.Failure)
            assertTrue(ctx.stageEvent(PocketEventDraft("bad-${ctx.localTick}","bad","X".repeat(513))) is Result.Failure)
            if (failB) error("boom")
        }
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, a).getOrThrow()
            host.attachPocketRuntime("pocket-b", b).getOrThrow()

            host.tick().getOrThrow()
            assertTrue(host.readCampaignEvents(1L,10).events.isEmpty())
            assertEquals(listOf("evt-a-1"),host.readPocketEvents(PlayerLocationRegistry.DEFAULT_POCKET_ID,1L,10).getOrThrow().events.map{it.eventId})

            failB = true
            host.tick().getOrThrow() // B throws after staging => quarantined, no B commit; A continues
            assertTrue(host.isPocketQuarantined("pocket-b"))
            val afterFail = host.readPocketEvents("pocket-b",1L,10).getOrThrow()
            assertEquals(listOf("evt-b-1"), afterFail.events.map { it.eventId })
            assertEquals(listOf("evt-a-1","evt-a-2"),host.readPocketEvents(PlayerLocationRegistry.DEFAULT_POCKET_ID,1L,10).getOrThrow().events.map{it.eventId})
            assertTrue(afterFail.events.none { it.eventId == "evt-b-2" })

            // Fill journal to force gap (small journal instance not exposed; use many ticks on A only)
            // B is quarantined so only A events commit.
            repeat(260) { host.tick().getOrThrow() }
            val gapped = host.readPocketEvents(PlayerLocationRegistry.DEFAULT_POCKET_ID,cursor = 1L, limit = 10).getOrThrow()
            assertTrue(gapped.gap)
            assertTrue((gapped.oldestRetainedSequence ?: 0L) > 1L)
            assertTrue(gapped.events.isNotEmpty())
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }
}
