package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.ApplicationCommandStatus
import org.oncraft.net.NetCommand
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApplicationCommandHostTest {

    private fun <T> Result<T>.getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> error("Expected success but got ${error.message}")
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline=System.nanoTime()+5_000_000_000L
        while(System.nanoTime()<deadline){ if(condition())return; Thread.sleep(5) }
        assertTrue(condition(),message)
    }
    private fun queued(host: NetworkHost,n: Int=1) {
        awaitCondition("exact application queue size $n"){host.poll();host.pendingApplicationCommandCount==n}
    }
    private fun tickQueued(host: NetworkHost, n: Int=1) = run { queued(host,n); host.tick().getOrThrow() }
    private class FakeAppHandler : ApplicationCommandHandler {
        val prepared = mutableListOf<ApplicationCommandContext>()
        val committed = mutableListOf<ApplicationCommandContext>()
        var decisionFor: (ApplicationCommandContext) -> Result<ApplicationCommandDecision> = { ctx ->
            Result.Success(ApplicationCommandDecision.Accepted("OK", """{"ok":true}""") { committed += ctx; Result.Success(Unit) })
        }

        override fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision> {
            prepared += context
            return decisionFor(context)
        }
    }

    @Test
    fun `no handler keeps unavailable for normal and spectator`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            clients += NetworkClient.connect("player-1", host.port).getOrThrow()
            clients += NetworkClient.connect("player-2", host.port, spectator = true).getOrThrow()
            awaitCondition("handshake") { clients.forEach { it.poll() }; host.poll(); clients[0].ready && clients[1].ready && host.readyPlayerIds.size==2 }
            val before = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!

            clients[0].sendApplicationCommand(1L, "cmd-1", "quest.accept", "default", 0L, """{"a":1}""").getOrThrow()
            awaitCondition("result") { clients[0].poll(); host.poll(); clients[0].latestApplicationCommandResult != null }
            val res = clients[0].latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.UNAVAILABLE, res.status)
            assertEquals("NO_HANDLER", res.outcomeCode)

            clients[1].sendApplicationCommand(1L, "cmd-s", "quest.accept", "default", 0L, "{}").getOrThrow()
            awaitCondition("spec result") { clients[1].poll(); host.poll(); clients[1].latestApplicationCommandResult != null }
            assertEquals("NO_HANDLER", clients[1].latestApplicationCommandResult!!.outcomeCode)
            assertEquals(before, host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID))
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `campaign and pocket-step commands commit only after actual tick with authoritative context`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        val handler = FakeAppHandler()
        try {
            val rules = linkedMapOf(
                "camp.progress" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL),
                "pocket.act" to ApplicationCommandRule(ApplicationCommandScope.CURRENT_POCKET_STEP),
            )
            host.registerApplicationCommandHandler(rules, handler).getOrThrow()
            clients += NetworkClient.connect("player-1", host.port).getOrThrow()
            clients += NetworkClient.connect("player-2", host.port).getOrThrow()
            awaitCondition("handshake") { clients.forEach { it.poll() }; host.poll(); clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2") }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            // queue both commands; no prepare/commit during poll
            clients[1].sendApplicationCommand(1L, "cmd-b", "pocket.act", "pocket-b", host.playerLocation("player-2").generation, """{"v":2}""").getOrThrow()
            queued(host,1)
            clients[0].sendApplicationCommand(1L, "cmd-a", "camp.progress", "default", host.playerLocation("player-1").generation, """{"v":1}""").getOrThrow()
            queued(host,2)
            assertTrue(handler.prepared.isEmpty())
            assertTrue(handler.committed.isEmpty())

            val tickRes = host.tick().getOrThrow()
            awaitCondition("results") { clients.forEach { it.poll() }; host.poll(); clients.all { it.latestApplicationCommandResult != null } }

            val r1 = clients[0].latestApplicationCommandResult!!
            val r2 = clients[1].latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, r1.status)
            assertEquals(ApplicationCommandStatus.ACCEPTED, r2.status)
            assertEquals(tickRes.tick, r1.committedHostTick)
            assertEquals(tickRes.tick, r2.committedHostTick)
            assertEquals(2, handler.committed.size)
            // stable order by playerId/requestId => player-1 then player-2
            assertEquals(listOf("player-1", "player-2"), handler.committed.map { it.playerId })
            assertEquals("default", handler.committed[0].pocketId)
            assertEquals("pocket-b", handler.committed[1].pocketId)
            assertEquals(host.hostTick, handler.committed[0].committedHostTick)
            assertEquals(host.pocketSnapshot("pocket-b")!!.tick, handler.committed[1].localTick)
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `unknown type malformed result failed commit and rejection behave safely`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val handler = FakeAppHandler()
        host.registerApplicationCommandHandler(mapOf("ok.cmd" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL)), handler).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition("ready") { client.poll(); host.poll(); client.ready && host.readyPlayerIds==listOf("player-1") }

            // unknown type
            client.sendApplicationCommand(1L, "cmd-u", "nope.cmd", "default", 0L, "{}").getOrThrow()
            awaitCondition("unknown") { client.poll(); host.poll(); client.latestApplicationCommandResult != null }
            assertEquals(ApplicationCommandStatus.REJECTED, client.latestApplicationCommandResult!!.status)
            assertEquals("UNKNOWN_COMMAND_TYPE", client.latestApplicationCommandResult!!.outcomeCode)

            // rejected decision, no commit
            handler.decisionFor = { _ -> Result.Success(ApplicationCommandDecision.Rejected("BAD_RULE", null)) }
            client.sendApplicationCommand(2L, "cmd-r", "ok.cmd", "default", 0L, "{}").getOrThrow()
            tickQueued(host)
            awaitCondition("rejected") { client.poll(); host.poll(); client.latestApplicationCommandResult?.requestId == 2L }
            assertEquals(ApplicationCommandStatus.REJECTED, client.latestApplicationCommandResult!!.status)
            assertEquals("BAD_RULE", client.latestApplicationCommandResult!!.outcomeCode)
            assertTrue(handler.committed.isEmpty())

            // malformed result precommit => quarantine
            var invalidCommitCalled=false
            handler.decisionFor = { _ -> Result.Success(ApplicationCommandDecision.Accepted("", null) { invalidCommitCalled=true; Result.Success(Unit) }) }
            client.sendApplicationCommand(3L, "cmd-m", "ok.cmd", "default", 0L, "{}").getOrThrow()
            tickQueued(host)
            awaitCondition("malformed") { client.poll(); host.poll(); client.latestApplicationCommandResult?.requestId == 3L }
            assertEquals(ApplicationCommandStatus.UNAVAILABLE, client.latestApplicationCommandResult!!.status)
            assertEquals("HANDLER_FAILED", client.latestApplicationCommandResult!!.outcomeCode)
            assertFalse(invalidCommitCalled)
            assertTrue(handler.committed.isEmpty())
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `failed commit and throw quarantine handler but keep movement healthy`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val handler = FakeAppHandler()
        host.registerApplicationCommandHandler(mapOf("ok.cmd" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL)), handler).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition("ready") { client.poll(); host.poll(); client.ready && host.readyPlayerIds==listOf("player-1") }

            val appState = mutableListOf<String>()
            handler.decisionFor = { ctx ->
                Result.Success(ApplicationCommandDecision.Accepted("OK", null) {
                    // atomic app-owned: fail without mutating state
                    Result.Failure(OnCraftError.ValidationError("boom"))
                })
            }
            client.sendApplicationCommand(1L, "cmd-f", "ok.cmd", "default", 0L, "{}").getOrThrow()
            tickQueued(host)
            awaitCondition("failed commit") { client.poll(); host.poll(); client.latestApplicationCommandResult?.requestId == 1L }
            assertEquals(ApplicationCommandStatus.UNAVAILABLE, client.latestApplicationCommandResult!!.status)
            assertTrue(appState.isEmpty())

            // handler quarantined, future calls unavailable but movement healthy
            client.sendApplicationCommand(2L, "cmd-after", "ok.cmd", "default", 0L, "{}").getOrThrow()
            awaitCondition("after quarantine") { client.poll(); host.poll(); client.latestApplicationCommandResult?.requestId == 2L }
            assertEquals("NO_HANDLER", client.latestApplicationCommandResult!!.outcomeCode)

            client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition("input queued") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow()
            val moved = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            assertTrue(kotlin.math.abs(moved.vx)+kotlin.math.abs(moved.vy)>0.0)
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `stale location and policy pause cadence are enforced`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        val handler = FakeAppHandler()
        try {
            host.registerApplicationCommandHandler(mapOf(
                "pocket.act" to ApplicationCommandRule(ApplicationCommandScope.CURRENT_POCKET_STEP),
                "camp.act" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL),
            ), handler).getOrThrow()
            clients += NetworkClient.connect("player-1", host.port).getOrThrow()
            clients += NetworkClient.connect("player-2", host.port).getOrThrow()
            awaitCondition("ready") { clients.forEach { it.poll() }; host.poll(); clients.all { it.ready } && host.readyPlayerIds.size==2 }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            val genA = host.playerLocation("player-1").generation

            // stale A->B->A between poll and tick
            clients[0].sendApplicationCommand(1L, "cmd-stale", "camp.act", "default", genA, "{}").getOrThrow()
            queued(host)
            host.movePlayerToPocket("player-1", "pocket-b").getOrThrow()
            host.movePlayerToPocket("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID).getOrThrow()
            host.tick().getOrThrow()
            awaitCondition("stale result") { clients[0].poll(); host.poll(); clients[0].latestApplicationCommandResult?.requestId == 1L }
            assertEquals(ApplicationCommandStatus.STALE_LOCATION, clients[0].latestApplicationCommandResult!!.status)

            // paused current-pocket step rejects
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            val pausedGen = host.playerLocation("player-2").generation
            clients[1].sendApplicationCommand(1L, "cmd-paused", "pocket.act", "pocket-b", pausedGen, "{}").getOrThrow()
            tickQueued(host)
            awaitCondition("paused result") { clients[1].poll(); host.poll(); clients[1].latestApplicationCommandResult?.requestId == 1L }
            assertEquals(ApplicationCommandStatus.REJECTED, clients[1].latestApplicationCommandResult!!.status)
            assertEquals("STEP_NOT_EFFECTIVE", clients[1].latestApplicationCommandResult!!.outcomeCode)

            // campaign succeeds while paused
            clients[1].sendApplicationCommand(2L, "cmd-camp", "camp.act", "pocket-b", host.playerLocation("player-2").generation, "{}").getOrThrow()
            tickQueued(host)
            awaitCondition("camp while paused") { clients[1].poll(); host.poll(); clients[1].latestApplicationCommandResult?.requestId == 2L }
            assertEquals(ApplicationCommandStatus.ACCEPTED, clients[1].latestApplicationCommandResult!!.status)

            // off-cadence current-pocket step rejects (deterministic alignment)
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.cadence(2)).getOrThrow()
            // advance until nextHostTick would be odd (off-cadence for %2==0)
            while (((host.hostTick + 1) % 2L) == 0L) {
                host.tick().getOrThrow()
            }
            val offLoc = host.playerLocation("player-2")
            clients[1].sendApplicationCommand(3L, "cmd-off", "pocket.act", "pocket-b", offLoc.generation, "{}").getOrThrow()
            tickQueued(host) // off-cadence
            awaitCondition("off cadence") { clients[1].poll(); host.poll(); clients[1].latestApplicationCommandResult?.requestId == 3L }
            assertEquals(ApplicationCommandStatus.REJECTED, clients[1].latestApplicationCommandResult!!.status)
            assertEquals("STEP_NOT_EFFECTIVE", clients[1].latestApplicationCommandResult!!.outcomeCode)

            // policy generation change also stale
            val beforePolicyGen = host.playerLocation("player-2").generation
            clients[1].sendApplicationCommand(4L, "cmd-policy", "camp.act", "pocket-b", beforePolicyGen, "{}").getOrThrow()
            queued(host)
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.REALTIME).getOrThrow() // bumps policy generation
            host.tick().getOrThrow()
            awaitCondition("policy stale") { clients[1].poll(); host.poll(); clients[1].latestApplicationCommandResult?.requestId == 4L }
            assertEquals(ApplicationCommandStatus.STALE_LOCATION, clients[1].latestApplicationCommandResult!!.status)
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `disconnect pending cannot execute and checkpoint refuses attached handler`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val handler = FakeAppHandler()
        host.registerApplicationCommandHandler(mapOf("camp.act" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL)), handler).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition("ready") { client.poll(); host.poll(); client.ready && host.readyPlayerIds==listOf("player-1") }

            client.sendApplicationCommand(1L, "cmd-disc", "camp.act", "default", 0L, "{}").getOrThrow()
            queued(host)
            client.close()
            // let host observe disconnect
            awaitCondition("host closed command peer"){host.poll();host.disconnectedPlayerIds.contains("player-1")&&host.pendingApplicationCommandCount==0}
            host.tick().getOrThrow()
            assertTrue(handler.prepared.isEmpty(), "disconnected pending must not execute")

            val cp = host.captureCheckpoint()
            assertTrue(cp is Result.Failure)
            val msg = (cp as Result.Failure).error.message ?: ""
            assertTrue(msg.contains("handler"), "checkpoint should refuse attached handler: $msg")
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `registration validates rules and callback guards prevent host reentry`() {
        val host=NetworkHost.bind(port=0).getOrThrow()
        val handler=FakeAppHandler()
        try {
            val rule=ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL)
            assertTrue(host.captureCheckpoint() is Result.Success)
            assertTrue(host.registerApplicationCommandHandler(mapOf("admin.kick" to rule),handler) is Result.Failure)
            assertTrue(host.registerApplicationCommandHandler(emptyMap(),handler) is Result.Failure)
            val rules=linkedMapOf("camp.act" to rule)
            host.registerApplicationCommandHandler(rules,handler).getOrThrow()
            rules.clear()
            assertTrue(host.registerApplicationCommandHandler(mapOf("other" to rule),handler) is Result.Failure)
            val c=NetworkClient.connect("player-1",host.port).getOrThrow()
            val spectator=NetworkClient.connect("watcher",host.port,spectator=true).getOrThrow()
            try {
                awaitCondition("both ready"){c.poll();spectator.poll();host.poll();c.ready&&spectator.ready&&host.readyPlayerIds.size==2}
                spectator.sendApplicationCommand(1L,"spec","camp.act","wrong",0L,"{}").getOrThrow()
                awaitCondition("spectator unavailable"){host.poll();spectator.poll();spectator.latestApplicationCommandResult?.requestId==1L}
                assertEquals(ApplicationCommandStatus.UNAVAILABLE,spectator.latestApplicationCommandResult!!.status)
                assertNull(spectator.latestApplicationCommandResult!!.payload)
                assertTrue(handler.prepared.isEmpty())
                var guardChecks=0
                handler.decisionFor={ _ ->
                    assertTrue(host.tick() is Result.Failure); assertTrue(host.captureCheckpoint() is Result.Failure)
                    assertTrue(host.movePlayerToPocket("player-1","default") is Result.Failure)
                    assertEquals(0,host.poll()); host.close(); guardChecks++
                    throw IllegalStateException("private app body must not escape")
                }
                c.sendApplicationCommand(1L,"throw","camp.act","default",host.playerLocation("player-1").generation,"{}").getOrThrow()
                tickQueued(host)
                awaitCondition("handler failure"){c.poll();host.poll();c.latestApplicationCommandResult?.requestId==1L}
                assertEquals(1,guardChecks); assertTrue(c.connected)
                assertEquals("HANDLER_FAILED",c.latestApplicationCommandResult!!.outcomeCode)
                assertNull(c.latestApplicationCommandResult!!.payload)
                assertTrue(host.captureCheckpoint() is Result.Failure)
            }finally{c.close();spectator.close()}
        }finally{host.close()}
    }
}
