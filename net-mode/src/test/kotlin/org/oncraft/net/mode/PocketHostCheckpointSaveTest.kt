package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.PocketEventsScope
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveRegistry
import org.oncraft.save.model.SaveSection
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PocketHostCheckpointSaveTest {

    private class StagingRuntime(
        private val onStep: (PocketStepContext) -> Unit = {},
    ) : PocketRuntime {
        override fun onPocketStep(context: PocketStepContext) = onStep(context)
    }

    private class CounterRuntime(
        override val checkpointTypeId: String,
        override val checkpointSchemaVersion: Int = 1,
        initial: Int = 0,
        private val eventType: String,
    ) : CheckpointablePocketRuntime {
        var counter: Int = initial
        var failCapture: Boolean = false
        override fun onPocketStep(context: PocketStepContext) {
            counter += 1
            context.stageEvent(PocketEventDraft("evt-$checkpointTypeId-${context.localTick}", eventType, "c=$counter", PocketEventScope.CAMPAIGN)).getOrThrow()
        }
        override fun captureCheckpointPayload(): Result<String> {
            if (failCapture) return Result.Failure(OnCraftError.ValidationError("capture failed"))
            return Result.Success("counter=$counter")
        }
    }

    private class CountingServerFactory(private val delegate: NetServerFactory = PlaintextNetTransportFactory) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> { bindCalls++; return delegate.bind(port, maxFrameBytes) }
        override fun bind(bindAddress: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls += 1
            return delegate.bind(bindAddress, port, maxFrameBytes)
        }
    }

    /** Application-owned save section envelope. sectionVersion is NOT persisted by SaveRegistry; version is explicit in payload. */
    private class PocketHostSaveSection(
        private val checkpointJson: String,
    ) : SaveSection {
        override val sectionId: String = SECTION_ID
        override val sectionVersion: Int = 1
        override fun serialize(): Any = mapOf(
            "version" to 1,
            "checkpointJson" to checkpointJson,
        )
    }

    @Test
    fun `checkpoint survives real save file round trip and restores fresh host`(@TempDir saveDir: Path) {
        val slot = "pocket-host-save"
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        val rejoined = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake/admission did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } &&
                    host.readyPlayerIds == listOf("player-1", "player-2") &&
                    host.connectedClientCount == 2
            }

            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            // distinct positions
            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("turn", mapOf("amount" to "1")), NetCommand("thrust", mapOf("amount" to "0.5")))).getOrThrow()
            awaitCondition(message="both inputs queued"){host.poll(); clients.forEach{it.poll()}; host.pendingInputCount==2}
            host.tick().getOrThrow() // apply inputs
            host.tick().getOrThrow()
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()

            // journal event with Unicode text
            val unicode = "Привет-שלום-🌍"
            val runtime = StagingRuntime { ctx ->
                ctx.stageEvent(PocketEventDraft("evt-${ctx.localTick}", "camp", unicode, PocketEventScope.CAMPAIGN)).getOrThrow()
            }
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, runtime).getOrThrow()
            host.tick().getOrThrow()
            assertTrue(host.detachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID))

            val beforeA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val beforeB = host.pocketSnapshot("pocket-b")!!
            val posA = beforeA.players.single { it.playerId == "player-1" }
            val posB = beforeB.players.single { it.playerId == "player-2" }
            val journalBefore = host.readCampaignEvents(1L, 100)
            val nextSeqBefore = journalBefore.nextSequence
            val hostTickBefore = host.hostTick
            assertTrue(journalBefore.events.any { it.payload == unicode })
            assertTrue(beforeB.tick < hostTickBefore)

            // Capture a committed tick while both real clients are still admitted.
            assertEquals(2,host.connectedClientCount)
            val checkpoint = host.captureCheckpoint().getOrThrow()
            assertTrue(checkpoint.pockets.flatMap{it.world.players}.any{it.x!=0.0||it.y!=0.0||it.vx!=0.0||it.vy!=0.0})
            val registry = SaveRegistry()
            val service = GameSaveService(saveDir = saveDir, registry = registry)
            val savePath = saveHost(host, registry, service, slot).getOrThrow()
            assertTrue(Files.exists(savePath))
            assertFalse(Files.exists(saveDir.resolve("$slot.json.tmp")))
            assertEquals(checkpoint,host.captureCheckpoint().getOrThrow())

            // Close original host, then load from disk with fresh service/registry.
            host.close()
            val loadRegistry = SaveRegistry()
            val loadService = GameSaveService(saveDir = saveDir, registry = loadRegistry)
            val loadedSave = loadService.load(slot).getOrThrow()
            val loadedCheckpoint = loadPocketHostCheckpoint(loadedSave.sections[SECTION_ID]).getOrThrow()

            assertEquals(checkpoint, loadedCheckpoint)

            restored = loadAndBind(loadedSave.sections[SECTION_ID]).getOrThrow()
            val rh = restored!!
            assertEquals(hostTickBefore, rh.hostTick)
            assertEquals(listOf("player-1", "player-2"), rh.reservedSavedPlayerIds)
            assertEquals(checkpoint,rh.captureCheckpoint().getOrThrow())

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

            // Journal/cursor and Unicode preserved.
            val observer = NetworkClient.connect("observer", rh.port, spectator = true).getOrThrow()
            rejoined += observer
            awaitCondition(message = "observer not ready") { observer.poll(); rh.poll(); observer.ready && rh.connectedClientCount >= 1 }
            observer.requestPocketEvents(1L, 1L, 32, PocketEventsScope.CAMPAIGN).getOrThrow()
            awaitCondition(message = "campaign page missing") { observer.poll(); rh.poll(); observer.latestPocketEventsPage != null }
            val page = observer.latestPocketEventsPage!!
            assertTrue(page.events.any { it.payload == unicode })
            assertEquals(nextSeqBefore,page.nextSequence)

            // Rejoin both; await actual host admission.
            val c1 = NetworkClient.connect("player-1", rh.port).getOrThrow()
            rejoined += c1
            awaitCondition(message = "player-1 not admitted") { c1.poll(); rh.poll(); c1.ready && rh.readyPlayerIds.contains("player-1") }
            val c2 = NetworkClient.connect("player-2", rh.port).getOrThrow()
            rejoined += c2
            awaitCondition(message = "player-2 not admitted") { c2.poll(); rh.poll(); c2.ready && rh.readyPlayerIds.contains("player-2") }
            assertEquals(emptyList<String>(), rh.reservedSavedPlayerIds)

        } finally {
            clients.forEach { runCatching { it.close() } }
            rejoined.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
        }
    }

    @Test
    fun `invalid or unsupported save does not bind listener and rejected capture does not overwrite good slot`(@TempDir saveDir: Path) {
        val slot = "pocket-host-save"
        val counting = CountingServerFactory()

        val registry=SaveRegistry()
        val service=GameSaveService(saveDir,registry)
        // Build a good save first.
        val source = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val client = NetworkClient.connect("player-1", source.port).getOrThrow()
        try {
            awaitCondition(message = "admitted") { client.poll(); source.poll(); client.ready && source.readyPlayerIds.contains("player-1") }
            saveHost(source,registry,service,slot).getOrThrow()
        } finally {
            runCatching { client.close() }
            runCatching { source.close() }
        }

        val goodBytes = Files.readAllBytes(saveDir.resolve("$slot.json"))

        // Unsupported capture (attached runtime) must fail before register/save; existing good slot unchanged.
        val live = NetworkHost.bind(port = 0).getOrThrow()
        try {
            live.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, StagingRuntime()).getOrThrow()
            val priorSection=registry.registered()[SECTION_ID]
            val rejected = saveHost(live,registry,service,slot)
            assertTrue(rejected is Result.Failure)
            assertTrue(registry.registered()[SECTION_ID] === priorSection)
            // Actual shared write path returned before touching registry or save.
            assertTrue(goodBytes.contentEquals(Files.readAllBytes(saveDir.resolve("$slot.json"))))
        } finally {
            runCatching { live.close() }
        }

        // Load good save for negative cases.
        val goodSave = GameSaveService(saveDir = saveDir, registry = SaveRegistry()).load(slot).getOrThrow()
        val goodSection = goodSave.sections[SECTION_ID]!!

        // Missing section
        assertFailClosedBeforeBind(null, counting)

        // Wrong version / bad type / unknown field / bad checkpointJson type / malformed inner
        assertFailClosedBeforeBind(textNode("not-object"), counting)
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 1)), counting) // missing checkpointJson
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 1, "checkpointJson" to "{}", "extra" to true)), counting)
        assertFailClosedBeforeBind(objectNode(mapOf("version" to "1", "checkpointJson" to "{}")), counting) // string version
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 1.0, "checkpointJson" to "{}")), counting) // float
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 2, "checkpointJson" to "{}")), counting)
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 1, "checkpointJson" to 123)), counting)
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 1, "checkpointJson" to "{")), counting) // malformed inner
        assertFailClosedBeforeBind(objectNode(mapOf("version" to 1, "checkpointJson" to "x".repeat(PocketHostCheckpoint.MAX_JSON_BYTES + 1))), counting) // oversize

        // Good section still loads after all rejected cases.
        val restored = loadAndBind(goodSection,counting).getOrThrow()
        try {
            assertTrue(restored.port > 0)
        } finally {
            restored.close()
        }

        // Counting factory: only the successful bind above should have bound.
        assertEquals(1, counting.bindCalls)
        assertTrue(goodBytes.contentEquals(Files.readAllBytes(saveDir.resolve("$slot.json"))))
    }

    @Test
    fun `checkpoint file preserves signed zero and full precision doubles`(@TempDir saveDir: Path) {
        val negZero = -0.0
        val xBits = 0x3ff0000000000001L // 1.0000000000000002
        val checkpoint = PocketHostCheckpoint(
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
                    world = NetworkWorldState(
                        tick = 1L,
                        players = listOf(
                            PlayerWorldState("player-1", Double.fromBits(xBits), negZero, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
                        ),
                    ),
                ),
            ),
            locations = listOf(PlayerLocation("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID, 0L)),
            journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
        )

        val registry=SaveRegistry(); val service=GameSaveService(saveDir,registry)
        val json=PocketHostCheckpointCodec.encode(checkpoint).getOrThrow()
        registry.register(PocketHostSaveSection(json))
        service.save("bit-exact").getOrThrow()
        val loaded=GameSaveService(saveDir,SaveRegistry()).load("bit-exact").getOrThrow()
        val decoded=loadPocketHostCheckpoint(loaded.sections[SECTION_ID]).getOrThrow()
        assertEquals(checkpoint,decoded)
        val p = decoded.pockets.single().world.players.single()
        assertEquals(xBits, p.x.toBits())
        assertEquals(negZero.toBits(), p.y.toBits())
        assertTrue(1.0 / p.y < 0.0)
    }

    @Test
    fun `v2 runtime checkpoint survives disk round trip and restore continues`(@TempDir saveDir: Path) {
        val slot = "pocket-host-v2"
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        val rejoined = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake/admission did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2") && host.connectedClientCount == 2
            }

            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            val alpha = CounterRuntime("runtime.alpha", 1, initial = 0, eventType = "alpha.שלום")
            val beta = CounterRuntime("runtime.beta", 2, initial = 100, eventType = "beta")
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, alpha).getOrThrow()
            host.attachPocketRuntime("pocket-b", beta).getOrThrow()

            // distinct commands queued before pausing B
            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("turn", mapOf("amount" to "1")), NetCommand("thrust", mapOf("amount" to "0.5")))).getOrThrow()
            awaitCondition(message = "both inputs queued") { host.poll(); clients.forEach { it.poll() }; host.pendingInputCount == 2 }
            host.tick().getOrThrow() // both queued commands apply while both pockets are realtime
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.tick().getOrThrow() // A steps, B one scheduled turn step
            host.tick().getOrThrow() // A steps, B paused no turn

            val beforeA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val beforeB = host.pocketSnapshot("pocket-b")!!
            val posA = beforeA.players.single { it.playerId == "player-1" }
            val posB = beforeB.players.single { it.playerId == "player-2" }
            assertTrue(beforeA.tick > beforeB.tick) // separate clocks
            assertTrue(posA.x != 0.0 || posA.vx != 0.0)
            assertTrue(posB.x != 0.0 || posB.y != 0.0 || posB.vx != 0.0 || posB.vy != 0.0)

            val journalBefore = host.readCampaignEvents(1L, 200)
            assertTrue(journalBefore.events.any { it.type == "alpha.שלום" })
            assertTrue(journalBefore.events.any { it.type == "beta" })

            // Capture while connected and quiescent, save through existing section/service.
            val checkpoint = host.captureCheckpoint().getOrThrow()
            assertEquals(PocketHostCheckpoint.VERSION_WITH_RUNTIMES, checkpoint.version)
            assertEquals(listOf("default", "pocket-b"), checkpoint.runtimeSnapshots.map { it.pocketId })
            assertEquals("counter=3", checkpoint.runtimeSnapshots.first { it.pocketId == "default" }.payload)
            assertEquals("counter=102", checkpoint.runtimeSnapshots.first { it.pocketId == "pocket-b" }.payload)

            val registry = SaveRegistry()
            val service = GameSaveService(saveDir = saveDir, registry = registry)
            val savePath = saveHost(host, registry, service, slot).getOrThrow()
            assertTrue(Files.exists(savePath))
            assertFalse(Files.exists(saveDir.resolve("$slot.json.tmp")))

            // Failure capture preserves known good disk bytes and registry.
            val goodBytes = Files.readAllBytes(savePath)
            val registeredBefore = registry.registered()
            alpha.failCapture = true
            val failed = saveHost(host, registry, service, slot)
            assertTrue(failed is Result.Failure)
            assertTrue(goodBytes.contentEquals(Files.readAllBytes(savePath)))
            assertEquals(registeredBefore, registry.registered())
            alpha.failCapture = false

            // Load from disk with fresh service/registry and strict decode.
            host.close()
            val loadRegistry = SaveRegistry()
            val loadService = GameSaveService(saveDir = saveDir, registry = loadRegistry)
            val loadedSave = loadService.load(slot).getOrThrow()
            val loadedCheckpoint = loadPocketHostCheckpoint(loadedSave.sections[SECTION_ID]).getOrThrow()
            assertEquals(checkpoint, loadedCheckpoint)
            assertEquals("counter=3", loadedCheckpoint.runtimeSnapshots.first { it.pocketId == "default" }.payload)
            assertEquals("counter=102", loadedCheckpoint.runtimeSnapshots.first { it.pocketId == "pocket-b" }.payload)

            // Missing second factory fails before any bind/creation.
            val counting = CountingServerFactory()
            val created = mutableListOf<CounterRuntime>()
            val missingFactory = mapOf<String, PocketRuntimeCheckpointFactory>(
                "runtime.alpha" to PocketRuntimeCheckpointFactory { snap ->
                    CounterRuntime(snap.typeId, snap.schemaVersion, 0, "alpha.שלום").also { created += it; it.counter = snap.payload.removePrefix("counter=").toInt() }.let { Result.Success(it) }
                }
                // runtime.beta missing
            )
            val missing = loadAndBind(loadedSave.sections[SECTION_ID], counting, missingFactory)
            assertTrue(missing is Result.Failure)
            assertEquals(0, counting.bindCalls)
            assertTrue(created.isEmpty())

            // Unknown/wrong schema factory fail closed.
            val wrongSchemaFactories = mapOf<String, PocketRuntimeCheckpointFactory>(
                "runtime.alpha" to PocketRuntimeCheckpointFactory { snap -> Result.Success(CounterRuntime(snap.typeId, 99, 0, "alpha.שלום").also { it.counter = snap.payload.removePrefix("counter=").toInt() }) },
                "runtime.beta" to PocketRuntimeCheckpointFactory { snap -> Result.Success(CounterRuntime(snap.typeId, snap.schemaVersion, 0, "beta").also { it.counter = snap.payload.removePrefix("counter=").toInt() }) },
            )
            val wrongSchemaCounting = CountingServerFactory()
            val wrongSchema = loadAndBind(loadedSave.sections[SECTION_ID], wrongSchemaCounting, wrongSchemaFactories)
            assertTrue(wrongSchema is Result.Failure)
            assertEquals(0, wrongSchemaCounting.bindCalls)

            // Good factories restore fresh runtime state.
            val restoredAlpha = CounterRuntime("runtime.alpha", 1, initial = 0, eventType = "alpha.שלום")
            val restoredBeta = CounterRuntime("runtime.beta", 2, initial = 0, eventType = "beta")
            val goodFactories = mapOf<String, PocketRuntimeCheckpointFactory>(
                "runtime.alpha" to PocketRuntimeCheckpointFactory { snap -> restoredAlpha.counter = snap.payload.removePrefix("counter=").toInt(); Result.Success(restoredAlpha) },
                "runtime.beta" to PocketRuntimeCheckpointFactory { snap -> restoredBeta.counter = snap.payload.removePrefix("counter=").toInt(); Result.Success(restoredBeta) },
            )
            restored = loadAndBind(loadedSave.sections[SECTION_ID], PlaintextNetTransportFactory, goodFactories).getOrThrow()
            val rh = restored!!
            assertEquals(checkpoint, rh.captureCheckpoint().getOrThrow())
            assertEquals(3, restoredAlpha.counter)
            assertEquals(102, restoredBeta.counter)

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
            assertEquals(journalBefore, rh.readCampaignEvents(1L, 200))

            // Real clients reconnect to correct pocket.
            val c1 = NetworkClient.connect("player-1", rh.port).getOrThrow(); rejoined += c1
            awaitCondition(message = "p1 admitted") { c1.poll(); rh.poll(); c1.ready && rh.readyPlayerIds.contains("player-1") }
            val c2 = NetworkClient.connect("player-2", rh.port).getOrThrow(); rejoined += c2
            awaitCondition(message = "p2 admitted") { c2.poll(); rh.poll(); c2.ready && rh.readyPlayerIds.contains("player-2") }
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, rh.playerLocation("player-1").pocketId)
            assertEquals("pocket-b", rh.playerLocation("player-2").pocketId)

            // Scheduled step B and A continue counters/journal without reset.
            val nextSeq = rh.readCampaignEvents(1L, 200).nextSequence
            rh.requestPocketTurnStep("pocket-b").getOrThrow()
            rh.tick().getOrThrow() // A realtime + B scheduled turn
            assertEquals(4, restoredAlpha.counter)
            assertEquals(103, restoredBeta.counter)
            val newEvents = rh.readCampaignEvents(nextSeq, 200).events
            assertTrue(newEvents.any { it.eventId == "evt-runtime.alpha-${afterA.tick + 1}" && it.type == "alpha.שלום" })
            assertTrue(newEvents.any { it.eventId == "evt-runtime.beta-${afterB.tick + 1}" && it.type == "beta" })
        } finally {
            clients.forEach { runCatching { it.close() } }
            rejoined.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
        }
    }

    private fun saveHost(host:NetworkHost, registry:SaveRegistry, service:GameSaveService, slot:String): Result<Path> {
        val checkpoint=when(val cp=host.captureCheckpoint()){
            is Result.Failure->return cp
            is Result.Success->cp.value
        }
        val json=when(val encoded=PocketHostCheckpointCodec.encode(checkpoint)){
            is Result.Failure->return encoded
            is Result.Success->encoded.value
        }
        registry.register(PocketHostSaveSection(json))
        return service.save(slot)
    }

    private fun loadAndBind(
        section:com.fasterxml.jackson.databind.JsonNode?,
        factory:NetServerFactory=PlaintextNetTransportFactory,
        runtimeFactories: Map<String, PocketRuntimeCheckpointFactory> = emptyMap(),
    ):Result<NetworkHost> =
        when(val cp=loadPocketHostCheckpoint(section)){
            is Result.Failure->cp
            is Result.Success->NetworkHost.bindFromCheckpoint(cp.value,port=0,serverFactory=factory,reconnectGraceTicks=100,runtimeFactories=runtimeFactories)
        }

    private fun assertFailClosedBeforeBind(sectionNode: com.fasterxml.jackson.databind.JsonNode?, counting: CountingServerFactory) {
        val before=counting.bindCalls
        val loaded=loadAndBind(sectionNode,counting)
        if(loaded is Result.Success)loaded.value.close()
        assertTrue(loaded is Result.Failure)
        assertEquals(before,counting.bindCalls)
    }

    private fun objectNode(fields: Map<String, Any?>): com.fasterxml.jackson.databind.node.ObjectNode {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val node = mapper.createObjectNode()
        for ((k, v) in fields) {
            when (v) {
                null -> node.putNull(k)
                is String -> node.put(k, v)
                is Int -> node.put(k, v)
                is Long -> node.put(k, v)
                is Double -> node.put(k, v)
                is Boolean -> node.put(k, v)
                else -> error("unsupported test value: $v")
            }
        }
        return node
    }

    private fun textNode(value: String): com.fasterxml.jackson.databind.node.TextNode =
        com.fasterxml.jackson.databind.node.TextNode.valueOf(value)

    companion object {
        private const val SECTION_ID: String = "pocket-host"

        fun loadPocketHostCheckpoint(sectionNode: com.fasterxml.jackson.databind.JsonNode?): Result<PocketHostCheckpoint> {
            if (sectionNode == null || sectionNode.isNull) {
                return Result.Failure(OnCraftError.ValidationError("Missing save section '$SECTION_ID'"))
            }
            if (!sectionNode.isObject) {
                return Result.Failure(OnCraftError.ValidationError("Section '$SECTION_ID' must be an object"))
            }
            val obj = sectionNode as com.fasterxml.jackson.databind.node.ObjectNode
            val fieldNames = linkedSetOf<String>()
            val it = obj.fieldNames()
            while (it.hasNext()) fieldNames += it.next()
            val expected = setOf("version", "checkpointJson")
            if (fieldNames != expected) {
                return Result.Failure(OnCraftError.ValidationError("Section '$SECTION_ID' must contain exactly fields $expected"))
            }

            val versionNode = obj.get("version")
            if (versionNode == null || !versionNode.isIntegralNumber || !versionNode.canConvertToInt() || versionNode.isFloatingPointNumber) {
                return Result.Failure(OnCraftError.ValidationError("Section '$SECTION_ID' version must be integral 1"))
            }
            val version = versionNode.intValue()
            if (version != 1) {
                return Result.Failure(OnCraftError.ValidationError("Section '$SECTION_ID' version must be 1"))
            }

            val checkpointNode = obj.get("checkpointJson")
            if (checkpointNode == null || !checkpointNode.isTextual) {
                return Result.Failure(OnCraftError.ValidationError("Section '$SECTION_ID' checkpointJson must be a string"))
            }
            val checkpointJson = checkpointNode.textValue()
            if (checkpointJson.length > PocketHostCheckpoint.MAX_JSON_BYTES || checkpointJson.toByteArray(Charsets.UTF_8).size > PocketHostCheckpoint.MAX_JSON_BYTES) {
                return Result.Failure(OnCraftError.ValidationError("Section '$SECTION_ID' checkpointJson exceeds strict bound"))
            }

            return PocketHostCheckpointCodec.decode(checkpointJson)
        }
    }

}
