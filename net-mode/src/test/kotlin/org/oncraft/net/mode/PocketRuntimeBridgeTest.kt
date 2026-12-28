package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.net.NetChecksum
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.runtime.mode.ModeHost
import org.oncraft.runtime.mode.RenderPolicy
import org.oncraft.runtime.mode.RuntimeModeConfig
import org.oncraft.runtime.mode.RuntimeModeId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocketRuntimeBridgeTest {

    private class ModeHostPocketRuntime(
        private val host: ModeHost,
    ) : PocketRuntime {
        val stepContexts = mutableListOf<PocketStepContext>()
        var closeCount = 0
        override fun onPocketStep(context: PocketStepContext) {
            stepContexts += context
            host.step(context.localTick)
        }
        override fun close() {
            closeCount += 1
            host.close()
        }
    }

    private class FailingPocketRuntime : PocketRuntime {
        var closeCount = 0
        override fun onPocketStep(context: PocketStepContext) {
            error("boom")
        }
        override fun close() { closeCount += 1 }
    }

    @Test
    fun `optional ModeHost runtimes are per-pocket isolated and lifecycle-bound`() {
        val hostA = ModeHost(InMemoryEventBus())
        val hostB = ModeHost(InMemoryEventBus())
        val runtimeA = ModeHostPocketRuntime(hostA)
        val runtimeB = ModeHostPocketRuntime(hostB)
        val modeA = hostA.register(
            RuntimeModeConfig(id = RuntimeModeId("pocket-a"), ecsEnabled = true, renderPolicy = RenderPolicy.HEADLESS),
            activate = true,
        )
        val modeB = hostB.register(
            RuntimeModeConfig(id = RuntimeModeId("pocket-b"), ecsEnabled = false, renderPolicy = RenderPolicy.HEADLESS),
            activate = true,
        )
        assertNotNull(modeA.world)
        assertNull(modeB.world)

        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, runtimeA).getOrThrow()
            host.attachPocketRuntime("pocket-b", runtimeB).getOrThrow()
            // Same instance reuse rejected (including after attach elsewhere).
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.attachPocketRuntime("pocket-b", runtimeA)))

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "inputs not queued") { host.poll(); host.pendingInputCount == 2 }
            host.tick().getOrThrow()
            host.tick().getOrThrow()
            awaitCondition(message = "snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) >= 2L }
            }

            val aStepsAfterRealtime = runtimeA.stepContexts.size
            val bStepsAfterRealtime = runtimeB.stepContexts.size
            assertTrue(aStepsAfterRealtime >= 2)
            assertTrue(bStepsAfterRealtime >= 2)
            assertTrue(runtimeA.stepContexts.all { it.pocketId == PlayerLocationRegistry.DEFAULT_POCKET_ID && it.hostTick == it.localTick })
            assertTrue(runtimeB.stepContexts.all { it.pocketId == "pocket-b" })
            assertEquals((1L..aStepsAfterRealtime.toLong()).toList(), runtimeA.stepContexts.map { it.localTick })
            assertEquals((1L..bStepsAfterRealtime.toLong()).toList(), runtimeB.stepContexts.map { it.localTick })

            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            val aBeforePauseWindow = runtimeA.stepContexts.size
            val bBeforePauseWindow = runtimeB.stepContexts.size
            val hostTickBeforeWindow = host.hostTick
            host.tick().getOrThrow() // A steps, B paused
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.requestPocketTurnStep("pocket-b").getOrThrow() // coalesced
            host.tick().getOrThrow() // A steps once normally, B one scheduled turn
            host.tick().getOrThrow() // A steps, B paused/no pending turn

            assertEquals(aBeforePauseWindow + 3, runtimeA.stepContexts.size)
            assertEquals(bBeforePauseWindow + 1, runtimeB.stepContexts.size)
            assertEquals(hostTickBeforeWindow + 3L, host.hostTick)

            // Fresh snapshots after pause window.
            awaitCondition(message = "fresh snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == host.hostTick }
            }
            val s1 = clients[0].latestSnapshot
            val s2 = clients[1].latestSnapshot
            assertNotNull(s1); assertNotNull(s2)
            assertEquals(NetChecksum.of(s1!!.state ?: ""), s1.checksum)
            assertEquals(NetChecksum.of(s2!!.state ?: ""), s2.checksum)

            // Occupied pocket cannot be unregistered.
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.unregisterPocket("pocket-b")))
            host.movePlayerToPocket("player-2", PlayerLocationRegistry.DEFAULT_POCKET_ID).getOrThrow()
            host.unregisterPocket("pocket-b").getOrThrow()
            assertEquals(1, runtimeB.closeCount, "runtime must be closed exactly once on unregister")
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
            assertEquals(1, runtimeA.closeCount, "runtime must be closed exactly once on host shutdown")
        }
    }

    @Test
    fun `failing pocket runtime quarantines only that pocket and keeps other simulating`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        val failing = FailingPocketRuntime()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.attachPocketRuntime("pocket-b", failing).getOrThrow()

            val aBefore = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val bBefore = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "inputs not queued") { host.poll(); host.pendingInputCount == 2 }
            host.tick().getOrThrow()

            val a = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val b = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            val bLocal = host.pocketSnapshot("pocket-b")!!.tick
            assertTrue(a.x > aBefore.x, "healthy pocket must keep simulating")
            assertEquals(bBefore.x, b.x, "quarantined pocket must not advance movement")
            assertEquals(0L, bLocal, "quarantined pocket local tick must not advance")
            assertTrue(host.isPocketQuarantined("pocket-b"))
            assertTrue(host.rejections.any { it.message.contains("quarantined") })

            // Stale command rejected, no backlog application.
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow()
            val bAfter = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertEquals(bBefore.x, bAfter.x)
            assertEquals(0L, host.pocketSnapshot("pocket-b")!!.tick)

            // Detach clears quarantine and closes runtime once; detach again does not double-close.
            assertTrue(host.detachPocketRuntime("pocket-b"))
            assertTrue(!host.isPocketQuarantined("pocket-b"))
            assertEquals(1, failing.closeCount)
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.attachPocketRuntime("pocket-b", failing)))
            assertTrue(!host.detachPocketRuntime("pocket-b"))
            assertEquals(1, failing.closeCount)
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
            assertEquals(1, failing.closeCount)
        }
    }
}
