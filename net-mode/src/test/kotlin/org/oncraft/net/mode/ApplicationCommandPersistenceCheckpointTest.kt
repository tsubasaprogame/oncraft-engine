package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.ApplicationCommandStatus
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ApplicationCommandPersistenceCheckpointTest {

    private fun <T> Result<T>.getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> error("Expected success but got ${error.message}")
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue(condition(), message)
    }

    private fun queued(host: NetworkHost, n: Int = 1) {
        awaitCondition("exact application queue size $n") { host.poll(); host.pendingApplicationCommandCount == n }
    }

    private class CountingServerFactory(private val delegate: NetServerFactory = PlaintextNetTransportFactory) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> { bindCalls++; return delegate.bind(port, maxFrameBytes) }
        override fun bind(bindAddress: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls += 1
            return delegate.bind(bindAddress, port, maxFrameBytes)
        }
    }

    private class PersistentAdapter(
        override val handlerTypeId: String = "test.app",
        override val handlerSchemaVersion: Int = 1,
        initialState: String = "count=0",
    ) : ApplicationCommandPersistenceAdapter {
        var state: String = initialState
        var commits: Int = 0
        var prepareCalls: Int = 0
        var restoreCalls: Int = 0
        var closeCalls: Int = 0
        private fun persistedCount(): Int = state.removePrefix("count=").toIntOrNull() ?: 0
        override fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision> {
            prepareCalls += 1
            return Result.Success(ApplicationCommandDecision.Accepted("OK", """{"state":"$state","cmd":"${context.commandId}"}""") {
                val next = persistedCount() + 1
                commits += 1
                state = "count=$next"
                Result.Success(Unit)
            })
        }
        override fun captureAppState(): Result<String> = Result.Success(state)
        override fun restoreAppState(payload: String): Result<Unit> { restoreCalls += 1; state = payload; return Result.Success(Unit) }
        override fun close() { closeCalls += 1 }
    }

    private class Factory(
        override val handlerTypeId: String = "test.app",
        override val handlerSchemaVersion: Int = 1,
        override val declaredRules: List<ApplicationCommandRuleSnapshot> = listOf(
            ApplicationCommandRuleSnapshot("camp.progress", ApplicationCommandScope.CAMPAIGN_GLOBAL),
        ),
        private val make: () -> ApplicationCommandPersistenceAdapter,
    ) : ApplicationCommandPersistenceFactory {
        var created: ApplicationCommandPersistenceAdapter? = null
        override fun create(): Result<ApplicationCommandPersistenceAdapter> {
            val a = make()
            created = a
            return Result.Success(a)
        }
    }

    @Test
    fun `accepted replay restore and conflict use explicit adapter api`() {
        val rules = mapOf("camp.progress" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL))
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val adapter = PersistentAdapter(initialState = "count=0")
        // register BEFORE connect (accept-thread race safety)
        host.registerPersistentApplicationCommandHandler(rules, adapter).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        val json: String
        try {
            awaitCondition("handshake") { client.poll(); host.poll(); client.ready && host.readyPlayerIds == listOf("player-1") }
            client.sendApplicationCommand(1L, "cmd-1", "camp.progress", "default", 0L, """{"op":"inc"}""").getOrThrow()
            queued(host, 1)
            val tick = host.tick().getOrThrow()
            awaitCondition("result") { client.poll(); host.poll(); client.latestApplicationCommandResult != null }
            val first = client.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, first.status)
            assertEquals(tick.tick, first.committedHostTick)
            assertEquals(1, adapter.commits)
            assertEquals("count=1", adapter.state)

            // legacy capture must fail closed when handler attached (before callback/wrapper capture)
            assertIs<Result.Failure>(host.captureCheckpoint())
            val checkpoint = host.captureApplicationCheckpoint().getOrThrow()
            json = PocketHostCheckpointCodec.encodeApplication(checkpoint).getOrThrow()
            val decoded = PocketHostCheckpointCodec.decodeApplication(json).getOrThrow()
            assertEquals(PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS, decoded.base.version)
            val snap = decoded.applicationCommandSnapshot
            assertEquals(1, snap.acceptedReceipts.size)
            assertEquals("count=1", snap.appStatePayload)
        } finally {
            runCatching { client.close() }
            host.close()
        }

        val restoredAdapter = PersistentAdapter(initialState = "stale")
        val factory = Factory(make = { restoredAdapter })
        val restoredHost = NetworkHost.bindFromApplicationCheckpoint(
            checkpoint = PocketHostCheckpointCodec.decodeApplication(json).getOrThrow(),
            port = 0,
            applicationCommandPersistenceFactory = factory,
        ).getOrThrow()
        val client2 = NetworkClient.connect("player-1", restoredHost.port).getOrThrow()
        try {
            awaitCondition("restored handshake") { client2.poll(); restoredHost.poll(); client2.ready && restoredHost.readyPlayerIds == listOf("player-1") }
            assertEquals("count=1", restoredAdapter.state)
            assertEquals(1, restoredAdapter.restoreCalls) // host restores exactly once

            // replay after reconnect: same commandId, new requestId, exact request => prior result, no mutation
            client2.sendApplicationCommand(2L, "cmd-1", "camp.progress", "default", 0L, """{"op":"inc"}""").getOrThrow()
            awaitCondition("replay") { client2.poll(); restoredHost.poll(); client2.latestApplicationCommandResult != null }
            val replay = client2.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, replay.status)
            assertEquals(2L, replay.requestId)
            assertEquals(1L, replay.committedHostTick)
            assertEquals(0, restoredAdapter.commits)
            assertEquals(0, restoredAdapter.prepareCalls)

            // conflict: same commandId different payload
            client2.sendApplicationCommand(3L, "cmd-1", "camp.progress", "default", 0L, """{"op":"DIFFERENT"}""").getOrThrow()
            awaitCondition("conflict") { client2.poll(); restoredHost.poll(); client2.latestApplicationCommandResult?.requestId == 3L }
            val conflict = client2.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.REJECTED, conflict.status)
            assertEquals("IDEMPOTENCY_CONFLICT", conflict.outcomeCode)
            assertEquals(0, restoredAdapter.commits)

            // fresh command after restore must commit using restored durable state (not reset count)
            client2.sendApplicationCommand(4L, "cmd-2", "camp.progress", "default", 0L, """{"op":"inc2"}""").getOrThrow()
            queued(restoredHost, 1)
            restoredHost.tick().getOrThrow()
            awaitCondition("fresh") { client2.poll(); restoredHost.poll(); client2.latestApplicationCommandResult?.requestId == 4L }
            assertEquals(ApplicationCommandStatus.ACCEPTED, client2.latestApplicationCommandResult!!.status)
            assertEquals(1, restoredAdapter.commits) // one new local commit after restore
            assertEquals("count=2", restoredAdapter.state) // durable total advanced from restored 1
        } finally {
            runCatching { client2.close() }
            restoredHost.close()
        }
    }

    @Test
    fun `legacy v1 v2 golden bytes unchanged and malformed v3 rejected`() {
        val v1 = PocketHostCheckpoint(
            version = PocketHostCheckpoint.VERSION,
            hostTick = 1L, seed = 1L, maxPlayers = 8,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = 0L,
            pockets = listOf(PocketCheckpointEntry(PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, PocketTimePolicy.REALTIME, 0L, NetworkWorldState(tick = 1L, players = emptyList()))),
            locations = emptyList(),
            journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
        )
        val v1Json = PocketHostCheckpointCodec.encode(v1).getOrThrow()
        val expectedV1 = """{"version":1,"hostTick":1,"seed":1,"maxPlayers":8,"defaultPocketId":"default","registryGeneration":0,"pockets":[{"pocketId":"default","localTick":1,"policy":{"mode":"REALTIME","cadenceTicks":1},"policyGeneration":0,"world":{"tick":1,"players":[]}}],"locations":[],"journal":{"nextSequence":1,"retained":[]}}"""
        assertEquals(expectedV1, v1Json)
        assertTrue(!v1Json.contains("applicationCommandSnapshot"))
        assertEquals(v1, PocketHostCheckpointCodec.decode(expectedV1).getOrThrow())

        val v2 = v1.copy(version = PocketHostCheckpoint.VERSION_WITH_RUNTIMES, runtimeSnapshots = listOf(
            PocketRuntimeCheckpointSnapshot("default", 1L, "runtime.alpha", 1, "payload")
        ))
        val v2Json = PocketHostCheckpointCodec.encode(v2).getOrThrow()
        assertTrue(v2Json.contains("\"runtimeSnapshots\""))
        assertTrue(!v2Json.contains("applicationCommandSnapshot"))
        assertEquals(v2, PocketHostCheckpointCodec.decode(v2Json).getOrThrow())

        assertIs<Result.Failure>(PocketHostCheckpointCodec.decode(v1Json.replace("\"version\":1", "\"version\":3")))
        assertIs<Result.Failure>(PocketHostCheckpointCodec.decode(v2Json.removeSuffix("}") + ",\"applicationCommandSnapshot\":{}}"))
    }

    @Test
    fun `factory mismatch thrown getter and byte budget fail closed before commit`() {
        val rules = mapOf("camp.progress" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL))
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val adapter = PersistentAdapter()
        host.registerPersistentApplicationCommandHandler(rules, adapter).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        val json: String
        try {
            awaitCondition("handshake") { client.poll(); host.poll(); client.ready }
            client.sendApplicationCommand(1L, "cmd-1", "camp.progress", "default", 0L, """{"op":"inc"}""").getOrThrow()
            queued(host, 1)
            host.tick().getOrThrow()
            awaitCondition("result") { client.poll(); host.poll(); client.latestApplicationCommandResult != null }
            json = PocketHostCheckpointCodec.encodeApplication(host.captureApplicationCheckpoint().getOrThrow()).getOrThrow()
        } finally {
            runCatching { client.close() }; host.close()
        }
        val cp = PocketHostCheckpointCodec.decodeApplication(json).getOrThrow()
        val counting = CountingServerFactory()
        val wrongType = NetworkHost.bindFromApplicationCheckpoint(cp, port = 0, serverFactory = counting, applicationCommandPersistenceFactory = Factory(handlerTypeId = "wrong", make = { PersistentAdapter(handlerTypeId = "wrong") }))
        assertIs<Result.Failure>(wrongType)
        assertEquals(0, counting.bindCalls)

        val counting2 = CountingServerFactory()
        val wrongRules = NetworkHost.bindFromApplicationCheckpoint(cp, port = 0, serverFactory = counting2, applicationCommandPersistenceFactory = Factory(
            declaredRules = listOf(ApplicationCommandRuleSnapshot("camp.progress", ApplicationCommandScope.CURRENT_POCKET_STEP)),
            make = { PersistentAdapter() },
        ))
        assertIs<Result.Failure>(wrongRules)
        assertEquals(0, counting2.bindCalls)

        var badClosed = 0
        val badAdapter = object : ApplicationCommandPersistenceAdapter {
            override val handlerTypeId: String get() = throw RuntimeException("boom")
            override val handlerSchemaVersion: Int = 1
            override fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision> = Result.Failure(OnCraftError.ValidationError("x"))
            override fun captureAppState(): Result<String> = Result.Success("s")
            override fun restoreAppState(payload: String): Result<Unit> = Result.Success(Unit)
            override fun close() { badClosed++ }
        }
        val counting3 = CountingServerFactory()
        val thrown = NetworkHost.bindFromApplicationCheckpoint(cp, port = 0, serverFactory = counting3, applicationCommandPersistenceFactory = Factory(make = { badAdapter }))
        assertIs<Result.Failure>(thrown)
        assertEquals(0, counting3.bindCalls)
        assertEquals(1, badClosed)
    }

    @Test
    fun `byte budget rejects before commit and replay still allowed when full`() {
        val rules = mapOf("camp.progress" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL))
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val commits = AtomicInteger(0)
        val adapter = object : ApplicationCommandPersistenceAdapter {
            override val handlerTypeId: String = "test.app"
            override val handlerSchemaVersion: Int = 1
            var state: String = "count=0"
            // 1500 U+0001 chars: UTF-8 1500 bytes (within result limit) but JSON-escaped as \u0001 => large ledger bytes.
            private val heavy = "\u0001".repeat(1500)
            override fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision> {
                return Result.Success(ApplicationCommandDecision.Accepted("OK", heavy) {
                    commits.incrementAndGet()
                    state = "count=${commits.get()}"
                    Result.Success(Unit)
                })
            }
            override fun captureAppState(): Result<String> = Result.Success(state)
            override fun restoreAppState(payload: String): Result<Unit> { state = payload; return Result.Success(Unit) }
        }
        host.registerPersistentApplicationCommandHandler(rules, adapter).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition("handshake") { client.poll(); host.poll(); client.ready }
            var nextReq = 1L
            var accepted = 0
            while (true) {
                val cmdId = "cmd-$nextReq"
                // Pace sends: host uses TokenBucketRateLimiter(8,8); keep test deterministic without lowering limits.
                Thread.sleep(160L)
                client.sendApplicationCommand(nextReq, cmdId, "camp.progress", "default", 0L, """{"n":$nextReq}""").getOrThrow()
                queued(host, 1)
                host.tick().getOrThrow()
                awaitCondition("r$nextReq") { client.poll(); host.poll(); client.latestApplicationCommandResult?.requestId == nextReq }
                val res = client.latestApplicationCommandResult!!
                if (res.status == ApplicationCommandStatus.REJECTED && res.outcomeCode == "IDEMPOTENCY_STORE_FULL") {
                    break
                }
                assertEquals(ApplicationCommandStatus.ACCEPTED, res.status)
                accepted++
                nextReq++
                assertTrue(nextReq < 200L, "byte budget should trigger before count cap")
            }
            val commitsBefore = commits.get()
            assertEquals(accepted, commitsBefore)
            assertTrue(accepted > 0, "test must accept at least one command before budget fill")
            assertTrue(accepted < ApplicationCommandCheckpointSnapshot.MAX_RECEIPTS_PER_PLAYER, "byte budget should trigger before per-player count cap")

            // existing accepted replay still works when full (no mutation)
            Thread.sleep(160L)
            client.sendApplicationCommand(nextReq + 1, "cmd-1", "camp.progress", "default", 0L, """{"n":1}""").getOrThrow()
            awaitCondition("replay-full") { client.poll(); host.poll(); client.latestApplicationCommandResult?.requestId == nextReq + 1 }
            val replay = client.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, replay.status)
            assertEquals(commitsBefore, commits.get())

            // checkpoint still valid
            val cp = host.captureApplicationCheckpoint().getOrThrow()
            val decoded = PocketHostCheckpointCodec.decodeApplication(PocketHostCheckpointCodec.encodeApplication(cp).getOrThrow()).getOrThrow()
            assertEquals(accepted, decoded.applicationCommandSnapshot.acceptedReceipts.size)
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `no-adapter quarantine and malformed receipts fail closed`() {
        val rules = mapOf("camp.progress" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL))
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val noAdapter = object : ApplicationCommandHandler {
            override fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision> =
                Result.Success(ApplicationCommandDecision.Rejected("NO", null))
        }
        host.registerApplicationCommandHandler(rules, noAdapter).getOrThrow()
        val c = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition("hs") { c.poll(); host.poll(); c.ready }
            assertIs<Result.Failure>(host.captureCheckpoint())
        } finally { runCatching { c.close() }; host.close() }

        val host2 = NetworkHost.bind(port = 0).getOrThrow()
        var closed = 0
        val bad = object : ApplicationCommandPersistenceAdapter {
            override val handlerTypeId: String = "test.app"
            override val handlerSchemaVersion: Int = 1
            override fun prepare(context: ApplicationCommandContext): Result<ApplicationCommandDecision> = throw RuntimeException("boom")
            override fun captureAppState(): Result<String> = Result.Success("s")
            override fun restoreAppState(payload: String): Result<Unit> = Result.Success(Unit)
            override fun close() { closed++ }
        }
        host2.registerPersistentApplicationCommandHandler(rules, bad).getOrThrow()
        val c2 = NetworkClient.connect("player-1", host2.port).getOrThrow()
        try {
            awaitCondition("hs2") { c2.poll(); host2.poll(); c2.ready }
            c2.sendApplicationCommand(1L, "cmd-q", "camp.progress", "default", 0L, """{"x":1}""").getOrThrow()
            queued(host2, 1)
            host2.tick().getOrThrow()
            awaitCondition("q") { c2.poll(); host2.poll(); c2.latestApplicationCommandResult != null }
            assertEquals(ApplicationCommandStatus.UNAVAILABLE, c2.latestApplicationCommandResult!!.status)
            assertIs<Result.Failure>(host2.captureCheckpoint())
            assertEquals(1, closed)
            host2.close()
            assertEquals(1, closed) // close once even if host.close called again path
        } finally { runCatching { c2.close() }; runCatching { host2.close() } }

        // malformed receipts (duplicate)
        val base = PocketHostCheckpoint(version = PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS, hostTick = 1L, seed = 1L, maxPlayers = 8, defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID, registryGeneration = 0L, pockets = listOf(PocketCheckpointEntry(PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, PocketTimePolicy.REALTIME, 0L, NetworkWorldState(1L, emptyList()))), locations = emptyList(), journal = JournalCheckpoint(1L, emptyList()))
        val snap = ApplicationCommandCheckpointSnapshot("test.app", 1, listOf(ApplicationCommandRuleSnapshot("camp.progress", ApplicationCommandScope.CAMPAIGN_GLOBAL)), "{}", listOf(
            ApplicationCommandReceipt("player-1", "cmd-1", "camp.progress", ApplicationCommandScope.CAMPAIGN_GLOBAL, "default", 0L, 0L, "0".repeat(64), "OK", null, 1L),
            ApplicationCommandReceipt("player-1", "cmd-1", "camp.progress", ApplicationCommandScope.CAMPAIGN_GLOBAL, "default", 0L, 0L, "1".repeat(64), "OK", null, 1L),
        ))
        assertIs<Result.Failure>(PocketHostCheckpointCodec.encodeApplication(ApplicationPocketHostCheckpoint(base, snap)))
    }

    @Test
    fun `pocket transfer preserves per-player receipt identity and replay before location gate`() {
        val rules = mapOf(
            "camp.progress" to ApplicationCommandRule(ApplicationCommandScope.CAMPAIGN_GLOBAL),
            "pocket.act" to ApplicationCommandRule(ApplicationCommandScope.CURRENT_POCKET_STEP),
        )
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val adapter = PersistentAdapter(initialState = "count=0")
        // Register persistent adapter before connect.
        host.registerPersistentApplicationCommandHandler(rules, adapter).getOrThrow()
        host.registerPocket("pocket-b").getOrThrow()

        val c1 = NetworkClient.connect("player-1", host.port).getOrThrow()
        val c2 = NetworkClient.connect("player-2", host.port).getOrThrow()
        val json: String
        // Original accepted requests/results captured before save (immutable evidence).
        val p1CmdId = "cmd-shared"
        val p1CmdType = "camp.progress"
        val p1Payload = """{"op":"p1"}"""
        val p1PocketId: String
        val p1Generation: Long
        val p1FirstCommittedTick: Long
        val p1FirstOutcome: String
        val p1FirstResultPayload: String?
        val p2CmdId = "cmd-shared"
        val p2CmdType = "camp.progress"
        val p2Payload = """{"op":"p2"}"""
        val p2PocketId: String
        val p2Generation: Long
        val p2FirstCommittedTick: Long
        val p2FirstOutcome: String
        val p2FirstResultPayload: String?
        try {
            awaitCondition("handshake") {
                c1.poll(); c2.poll(); host.poll()
                c1.ready && c2.ready && host.readyPlayerIds.sorted() == listOf("player-1", "player-2")
            }
            assertIs<Result.Success<PlayerLocation>>(host.movePlayerToPocket("player-2", "pocket-b"))
            val loc1 = host.playerLocation("player-1")
            val loc2 = host.playerLocation("player-2")
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, loc1.pocketId)
            assertEquals("pocket-b", loc2.pocketId)
            p1PocketId = loc1.pocketId
            p1Generation = loc1.generation
            p2PocketId = loc2.pocketId
            p2Generation = loc2.generation

            // Same commandId, distinct bound player identities => distinct accepted commits.
            Thread.sleep(160L)
            c1.sendApplicationCommand(1L, p1CmdId, p1CmdType, p1PocketId, p1Generation, p1Payload).getOrThrow()
            queued(host, 1)
            host.tick().getOrThrow()
            awaitCondition("p1 accepted") { c1.poll(); c2.poll(); host.poll(); c1.latestApplicationCommandResult?.requestId == 1L }
            val p1First = c1.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, p1First.status)
            assertEquals("OK", p1First.outcomeCode)
            p1FirstCommittedTick = p1First.committedHostTick!!
            p1FirstOutcome = p1First.outcomeCode!!
            p1FirstResultPayload = p1First.payload

            Thread.sleep(160L)
            c2.sendApplicationCommand(1L, p2CmdId, p2CmdType, p2PocketId, p2Generation, p2Payload).getOrThrow()
            queued(host, 1)
            host.tick().getOrThrow()
            awaitCondition("p2 accepted") { c1.poll(); c2.poll(); host.poll(); c2.latestApplicationCommandResult?.requestId == 1L }
            val p2First = c2.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, p2First.status)
            assertEquals("OK", p2First.outcomeCode)
            p2FirstCommittedTick = p2First.committedHostTick!!
            p2FirstOutcome = p2First.outcomeCode!!
            p2FirstResultPayload = p2First.payload
            assertTrue(p1FirstResultPayload != p2FirstResultPayload, "original accepted receipts must have distinguishable payloads")
            assertEquals(2, adapter.commits)
            assertEquals("count=2", adapter.state)

            // Save explicit v3 checkpoint.
            assertIs<Result.Failure>(host.captureCheckpoint())
            val cp = host.captureApplicationCheckpoint().getOrThrow()
            json = PocketHostCheckpointCodec.encodeApplication(cp).getOrThrow()
            val decoded = PocketHostCheckpointCodec.decodeApplication(json).getOrThrow()
            assertEquals(2, decoded.applicationCommandSnapshot.acceptedReceipts.size)
            assertTrue(decoded.applicationCommandSnapshot.acceptedReceipts.any { it.playerId == "player-1" && it.commandId == p1CmdId && it.pocketId == p1PocketId })
            assertTrue(decoded.applicationCommandSnapshot.acceptedReceipts.any { it.playerId == "player-2" && it.commandId == p2CmdId && it.pocketId == p2PocketId })
        } finally {
            runCatching { c1.close() }
            runCatching { c2.close() }
            host.close()
        }

        val restoredAdapter = PersistentAdapter(initialState = "stale")
        val factory = Factory(
            declaredRules = listOf(
                ApplicationCommandRuleSnapshot("camp.progress", ApplicationCommandScope.CAMPAIGN_GLOBAL),
                ApplicationCommandRuleSnapshot("pocket.act", ApplicationCommandScope.CURRENT_POCKET_STEP),
            ),
            make = { restoredAdapter },
        )
        val restoredHost = NetworkHost.bindFromApplicationCheckpoint(
            PocketHostCheckpointCodec.decodeApplication(json).getOrThrow(),
            port = 0,
            applicationCommandPersistenceFactory = factory,
        ).getOrThrow()
        val r1 = NetworkClient.connect("player-1", restoredHost.port).getOrThrow()
        val r2 = NetworkClient.connect("player-2", restoredHost.port).getOrThrow()
        try {
            awaitCondition("restored handshake") {
                r1.poll(); r2.poll(); restoredHost.poll()
                r1.ready && r2.ready && restoredHost.readyPlayerIds.sorted() == listOf("player-1", "player-2")
            }
            assertEquals("count=2", restoredAdapter.state)
            assertEquals(1, restoredAdapter.restoreCalls)
            assertEquals(p1PocketId, restoredHost.playerLocation("player-1").pocketId)
            assertEquals(p2PocketId, restoredHost.playerLocation("player-2").pocketId)

            val oldLoc1 = restoredHost.playerLocation("player-1")
            assertEquals(p1PocketId, oldLoc1.pocketId)
            assertEquals(p1Generation, oldLoc1.generation)
            assertIs<Result.Success<PlayerLocation>>(restoredHost.movePlayerToPocket("player-1", "pocket-b"))
            val movedLoc1 = restoredHost.playerLocation("player-1")
            assertEquals("pocket-b", movedLoc1.pocketId)
            assertTrue(movedLoc1.generation != oldLoc1.generation)

            val commitsBeforeReplay = restoredAdapter.commits
            val prepareBeforeReplay = restoredAdapter.prepareCalls

            // Replay prior exact original request (old pocket/generation/payload) with new transport requestId.
            // Must replay before location gate: no prepare/commit/queue.
            Thread.sleep(160L)
            r1.sendApplicationCommand(2L, p1CmdId, p1CmdType, p1PocketId, p1Generation, p1Payload).getOrThrow()
            awaitCondition("p1 replay") { r1.poll(); r2.poll(); restoredHost.poll(); r1.latestApplicationCommandResult?.requestId == 2L }
            val replay = r1.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, replay.status)
            assertEquals(p1FirstOutcome, replay.outcomeCode)
            assertEquals(p1FirstCommittedTick, replay.committedHostTick)
            assertEquals(p1FirstResultPayload, replay.payload)
            assertEquals(0, restoredHost.pendingApplicationCommandCount)
            assertEquals(commitsBeforeReplay, restoredAdapter.commits)
            assertEquals(prepareBeforeReplay, restoredAdapter.prepareCalls)

            // Same commandId but current pocket/generation (different location identity) => conflict, no mutation.
            Thread.sleep(160L)
            r1.sendApplicationCommand(3L, p1CmdId, p1CmdType, movedLoc1.pocketId, movedLoc1.generation, p1Payload).getOrThrow()
            awaitCondition("p1 conflict") { r1.poll(); r2.poll(); restoredHost.poll(); r1.latestApplicationCommandResult?.requestId == 3L }
            val conflict = r1.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.REJECTED, conflict.status)
            assertEquals("IDEMPOTENCY_CONFLICT", conflict.outcomeCode)
            assertEquals(commitsBeforeReplay, restoredAdapter.commits)
            assertEquals(prepareBeforeReplay, restoredAdapter.prepareCalls)

            // Fresh commandId at valid current pocket/generation => one actual commit with correct pocket context.
            Thread.sleep(160L)
            r1.sendApplicationCommand(4L, "cmd-new-after-move", "pocket.act", movedLoc1.pocketId, movedLoc1.generation, """{"op":"p1b"}""").getOrThrow()
            queued(restoredHost, 1)
            restoredHost.tick().getOrThrow()
            awaitCondition("p1 fresh after move") { r1.poll(); r2.poll(); restoredHost.poll(); r1.latestApplicationCommandResult?.requestId == 4L }
            val fresh = r1.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, fresh.status)
            assertEquals(commitsBeforeReplay + 1, restoredAdapter.commits)
            assertEquals(prepareBeforeReplay + 1, restoredAdapter.prepareCalls)

            // Other player's same commandId preserved own original outcome (independent identity).
            Thread.sleep(160L)
            r2.sendApplicationCommand(2L, p2CmdId, p2CmdType, p2PocketId, p2Generation, p2Payload).getOrThrow()
            awaitCondition("p2 replay preserved") { r1.poll(); r2.poll(); restoredHost.poll(); r2.latestApplicationCommandResult?.requestId == 2L }
            val p2Replay = r2.latestApplicationCommandResult!!
            assertEquals(ApplicationCommandStatus.ACCEPTED, p2Replay.status)
            assertEquals(p2FirstOutcome, p2Replay.outcomeCode)
            assertEquals(p2FirstCommittedTick, p2Replay.committedHostTick)
            assertEquals(p2FirstResultPayload, p2Replay.payload)
            assertEquals(0, restoredHost.pendingApplicationCommandCount)
            assertEquals(prepareBeforeReplay + 1, restoredAdapter.prepareCalls)
            assertEquals(commitsBeforeReplay + 1, restoredAdapter.commits)

            // Spectator path: spectator must never replay or mutate. Use a fresh spectator id.
            // (Existing-player-id spectator reconnect is not exercised here; see report limitation.)
            val spec = NetworkClient.connect("spectator-1", restoredHost.port, spectator = true).getOrThrow()
            try {
                awaitCondition("spectator ready") { r1.poll(); r2.poll(); spec.poll(); restoredHost.poll(); spec.ready }
                val commitsBeforeSpec = restoredAdapter.commits
                val prepareBeforeSpec = restoredAdapter.prepareCalls
                Thread.sleep(160L)
                spec.sendApplicationCommand(1L, p1CmdId, p1CmdType, p1PocketId, p1Generation, p1Payload).getOrThrow()
                awaitCondition("spectator unavailable") { r1.poll(); r2.poll(); spec.poll(); restoredHost.poll(); spec.latestApplicationCommandResult?.requestId == 1L }
                val specRes = spec.latestApplicationCommandResult!!
                assertEquals(ApplicationCommandStatus.UNAVAILABLE, specRes.status)
                assertEquals("NO_HANDLER", specRes.outcomeCode)
                assertEquals(0, restoredHost.pendingApplicationCommandCount)
                assertEquals(commitsBeforeSpec, restoredAdapter.commits)
                assertEquals(prepareBeforeSpec, restoredAdapter.prepareCalls)
            } finally {
                runCatching { spec.close() }
            }

            // Final checkpoint: both player receipts preserved (distinct identities), moved player has new accepted cmd.
            val cp2 = restoredHost.captureApplicationCheckpoint().getOrThrow()
            val snap2 = cp2.applicationCommandSnapshot
            assertEquals("count=3", snap2.appStatePayload)
            assertEquals(3, snap2.acceptedReceipts.size)
            assertTrue(snap2.acceptedReceipts.any { it.playerId == "player-1" && it.commandId == p1CmdId && it.pocketId == p1PocketId })
            assertTrue(snap2.acceptedReceipts.any { it.playerId == "player-1" && it.commandId == "cmd-new-after-move" && it.pocketId == "pocket-b" })
            assertTrue(snap2.acceptedReceipts.any { it.playerId == "player-2" && it.commandId == p2CmdId && it.pocketId == p2PocketId })
        } finally {
            runCatching { r1.close() }
            runCatching { r2.close() }
            restoredHost.close()
        }
    }

    @Test
    fun `v3 with runtime snapshots round trips and v2 semantics remain strict`() {
        val snap = ApplicationCommandCheckpointSnapshot(
            handlerTypeId = "test.app",
            handlerSchemaVersion = 1,
            rules = listOf(ApplicationCommandRuleSnapshot("camp.progress", ApplicationCommandScope.CAMPAIGN_GLOBAL)),
            appStatePayload = "{}",
            acceptedReceipts = emptyList(),
        )
        val base = PocketHostCheckpoint(
            version = PocketHostCheckpoint.VERSION_WITH_APP_COMMANDS,
            hostTick = 1L, seed = 1L, maxPlayers = 8,
            defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
            registryGeneration = 0L,
            pockets = listOf(PocketCheckpointEntry(PlayerLocationRegistry.DEFAULT_POCKET_ID, 1L, PocketTimePolicy.REALTIME, 0L, NetworkWorldState(tick = 1L, players = emptyList()))),
            locations = emptyList(),
            journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
            runtimeSnapshots = listOf(PocketRuntimeCheckpointSnapshot("default", 1L, "runtime.alpha", 1, "payload")),
        )
        val cp = ApplicationPocketHostCheckpoint(base, snap)
        val json = PocketHostCheckpointCodec.encodeApplication(cp).getOrThrow()
        val decoded = PocketHostCheckpointCodec.decodeApplication(json).getOrThrow()
        assertEquals(cp, decoded)
        assertEquals(3, decoded.base.version)
        assertTrue(decoded.base.runtimeSnapshots.isNotEmpty())
        assertNotNull(decoded.applicationCommandSnapshot)

        // legacy decode must reject v3 and cannot silently omit application state.
        assertIs<Result.Failure>(PocketHostCheckpointCodec.decode(json))
    }
}
