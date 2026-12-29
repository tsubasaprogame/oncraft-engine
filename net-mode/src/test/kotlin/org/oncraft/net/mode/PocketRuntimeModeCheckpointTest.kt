package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EntityId
import org.oncraft.ecs.save.EcsCodecRegistry
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.JacksonComponentCodec
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.net.NetCommand
import org.oncraft.runtime.mode.ModeHost
import org.oncraft.runtime.mode.RenderPolicy
import org.oncraft.runtime.mode.RuntimeModeConfig
import org.oncraft.runtime.mode.RuntimeModeId
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal data class ModeCheckpointCounter(val value:Int)
private val counterKey=ComponentKey.of<ModeCheckpointCounter>()
private val ecsCodec=EcsSnapshotCodec(EcsCodecRegistry.of(JacksonComponentCodec.of(counterKey)))

class PocketRuntimeModeCheckpointTest {

    private class CountingServerFactory(private val delegate: NetServerFactory = PlaintextNetTransportFactory) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> { bindCalls++; return delegate.bind(port, maxFrameBytes) }
        override fun bind(bindAddress: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls += 1
            return delegate.bind(bindAddress, port, maxFrameBytes)
        }
    }

    // Narrow test-side example (not generic ModeHost serialization). Cadence is 1; pocket controls pause/cadence.
    private class EcsModeRuntime private constructor(
        private val modeHost: ModeHost,
        private val entityId: EntityId,
    ) : CheckpointablePocketRuntime {
        override val checkpointTypeId: String = TYPE
        override val checkpointSchemaVersion: Int = SCHEMA

        override fun onPocketStep(context: PocketStepContext) {
            modeHost.step(context.localTick)
            val value = modeHost.mode(RuntimeModeId("ecs-pocket"))!!.world!!.require(entityId, counterKey).value
            context.stageEvent(PocketEventDraft("ecs-${context.localTick}", "ecs.step", "v=$value", PocketEventScope.LOCAL_POCKET)).getOrThrow()
        }

        override fun captureCheckpointPayload(): Result<String> = try {
            Result.Success(ecsCodec.saveToString(modeHost.mode(RuntimeModeId("ecs-pocket"))!!.world!!))
        } catch (t: Throwable) {
            Result.Failure(OnCraftError.ValidationError(t.message ?: "encode failed"))
        }

        override fun close() { modeHost.close() }

        fun counterValue(): Int = modeHost.mode(RuntimeModeId("ecs-pocket"))!!.world!!.require(entityId, counterKey).value
        fun identity(): EntityId = entityId
        fun ecsEnabled() = modeHost.mode(RuntimeModeId("ecs-pocket"))!!.world != null
        fun headless() = modeHost.report?.renderAllowed==false

        companion object {
            const val TYPE = "test.mode.ecs-counter"
            const val SCHEMA = 1

            fun create(initial: Int = 0): EcsModeRuntime {
                val host = ModeHost(InMemoryEventBus())
                val mode = host.register(
                    RuntimeModeConfig(RuntimeModeId("ecs-pocket"), tickEveryTicks = 1, backgroundTickEveryTicks = 1, ecsEnabled = true, renderPolicy = RenderPolicy.HEADLESS),
                    activate = true,
                )
                val world = mode.world!!
                val retired=world.create(); check(world.destroy(retired)); val entity = world.create()
                world.add(entity, counterKey, ModeCheckpointCounter(initial))
                mode.addSystem("counter-inc") { frame ->
                    val current = frame.world.require(entity, counterKey)
                    frame.world.add(entity, counterKey, ModeCheckpointCounter(current.value + 1))
                }
                return EcsModeRuntime(host, entity)
            }

            fun restore(payload: String): Result<EcsModeRuntime> {
                val host = ModeHost(InMemoryEventBus())
                try {
                    val mode = host.register(
                        RuntimeModeConfig(RuntimeModeId("ecs-pocket"), tickEveryTicks = 1, backgroundTickEveryTicks = 1, ecsEnabled = true, renderPolicy = RenderPolicy.HEADLESS),
                        activate = true,
                    )
                    val world = mode.world!!
                    ecsCodec.loadInto(world, payload) // preserves actual ECS entity IDs/generations
                    val entity=world.entities().singleOrNull() ?: error("expected one counter entity")
                    world.require(entity,counterKey)
                    mode.addSystem("counter-inc") { frame ->
                        val current = frame.world.require(entity, counterKey)
                        frame.world.add(entity, counterKey, ModeCheckpointCounter(current.value + 1))
                    }
                    return Result.Success(EcsModeRuntime(host, entity))
                } catch (t: Throwable) {
                    runCatching { host.close() }
                    return Result.Failure(OnCraftError.ValidationError(t.message ?: "restore failed"))
                }
            }
        }
    }

    private class ScalarModeRuntime private constructor(
        private val modeHost: ModeHost,
        private var counter: Int,
    ) : CheckpointablePocketRuntime {
        override val checkpointTypeId: String = TYPE
        override val checkpointSchemaVersion: Int = SCHEMA

        override fun onPocketStep(context: PocketStepContext) {
            modeHost.step(context.localTick)
            context.stageEvent(PocketEventDraft("scalar-${context.localTick}", "scalar.step", "v=$counter", PocketEventScope.CAMPAIGN)).getOrThrow()
        }

        override fun captureCheckpointPayload(): Result<String> = Result.Success("""{"counter":$counter}""")

        override fun close() { modeHost.close() }

        fun counterValue(): Int = counter
        fun ecsEnabled() = modeHost.mode(RuntimeModeId("scalar-pocket"))!!.world != null
        fun headless() = modeHost.report?.renderAllowed==false

        companion object {
            const val TYPE = "test.mode.scalar-counter"
            const val SCHEMA = 1
            private val mapper = com.fasterxml.jackson.databind.ObjectMapper().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

            fun create(initial: Int = 0): ScalarModeRuntime {
                val host = ModeHost(InMemoryEventBus())
                val mode = host.register(
                    RuntimeModeConfig(RuntimeModeId("scalar-pocket"), tickEveryTicks = 1, backgroundTickEveryTicks = 1, ecsEnabled = false, renderPolicy = RenderPolicy.HEADLESS),
                    activate = true,
                )
                val runtime = ScalarModeRuntime(host, initial)
                mode.onTick { runtime.counter += 1 }
                return runtime
            }

            fun restore(payload: String): Result<ScalarModeRuntime> {
                val host = ModeHost(InMemoryEventBus())
                try {
                    val node = mapper.readTree(payload)
                    if (!node.isObject || node.size() != 1 || !node.has("counter") || !node.get("counter").isIntegralNumber || !node.get("counter").canConvertToInt()) {
                        error("invalid scalar payload")
                    }
                    val counter = node.get("counter").asInt()
                    val mode = host.register(
                        RuntimeModeConfig(RuntimeModeId("scalar-pocket"), tickEveryTicks = 1, backgroundTickEveryTicks = 1, ecsEnabled = false, renderPolicy = RenderPolicy.HEADLESS),
                        activate = true,
                    )
                    val runtime = ScalarModeRuntime(host, counter)
                    mode.onTick { runtime.counter += 1 }
                    return Result.Success(runtime)
                } catch (t: Throwable) {
                    runCatching { host.close() }
                    return Result.Failure(OnCraftError.ValidationError(t.message ?: "restore failed"))
                }
            }
        }
    }

    @Test
    fun `mode-host ecs and non-ecs runtimes checkpoint and restore over real tcp`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        var restored: NetworkHost? = null
        val rejoined = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake/admission did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            val ecsRuntime = EcsModeRuntime.create(initial = 0)
            val scalarRuntime = ScalarModeRuntime.create(initial = 10)
            // separate ModeHosts / worlds / optionality
            assertTrue(ecsRuntime.ecsEnabled());assertFalse(scalarRuntime.ecsEnabled())
            host.attachPocketRuntime(PlayerLocationRegistry.DEFAULT_POCKET_ID, ecsRuntime).getOrThrow()
            host.attachPocketRuntime("pocket-b", scalarRuntime).getOrThrow()

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1.0")))).getOrThrow()
            awaitCondition(message = "both inputs queued") { host.poll(); clients.forEach { it.poll() }; host.pendingInputCount == 2 }
            host.tick().getOrThrow() // apply both actual queued inputs while both pockets realtime
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.tick().getOrThrow() // A steps, B scheduled turn
            host.tick().getOrThrow() // A steps, B paused

            assertEquals(3, ecsRuntime.counterValue())
            assertEquals(12, scalarRuntime.counterValue()) // one realtime and one scheduled turn

            val snapA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val snapB = host.pocketSnapshot("pocket-b")!!
            val journalBefore = host.readPocketEvents("default",1L, 200).getOrThrow()
            val nextSeqBefore = journalBefore.nextSequence
            assertTrue(journalBefore.events.any { it.type == "ecs.step" && it.sourcePocketId == "default" && it.scope == PocketEventScope.LOCAL_POCKET })
            assertTrue(journalBefore.events.any { it.type == "scalar.step" && it.sourcePocketId == "pocket-b" && it.scope == PocketEventScope.CAMPAIGN })
            assertFalse(host.readCampaignEvents().events.any {it.type=="ecs.step"});assertTrue(ecsRuntime.headless() && scalarRuntime.headless());val originalEntity=ecsRuntime.identity();assertTrue(originalEntity.generation>0)

            val cp = host.captureCheckpoint().getOrThrow()
            assertEquals(PocketHostCheckpoint.VERSION_WITH_RUNTIMES, cp.version)
            assertEquals(listOf("default", "pocket-b"), cp.runtimeSnapshots.map { it.pocketId })
            assertEquals(listOf(EcsModeRuntime.TYPE, ScalarModeRuntime.TYPE), cp.runtimeSnapshots.map { it.typeId })

            host.close()

            val counting = CountingServerFactory()
            val missing = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = counting, runtimeFactories = mapOf(
                EcsModeRuntime.TYPE to PocketRuntimeCheckpointFactory { EcsModeRuntime.restore(it.payload) }
                // scalar missing
            ))
            assertTrue(missing is Result.Failure)
            assertEquals(0, counting.bindCalls)

            val actualFactories=mapOf<String,PocketRuntimeCheckpointFactory>(
                EcsModeRuntime.TYPE to PocketRuntimeCheckpointFactory{snap -> if(snap.schemaVersion==EcsModeRuntime.SCHEMA)EcsModeRuntime.restore(snap.payload) else Result.Failure(OnCraftError.ValidationError("wrong schema"))},
                ScalarModeRuntime.TYPE to PocketRuntimeCheckpointFactory{snap -> if(snap.schemaVersion==ScalarModeRuntime.SCHEMA)ScalarModeRuntime.restore(snap.payload) else Result.Failure(OnCraftError.ValidationError("wrong schema"))})
            val wrongCounting=CountingServerFactory()
            val wrongCp=cp.copy(runtimeSnapshots=cp.runtimeSnapshots.map{if(it.typeId==ScalarModeRuntime.TYPE)it.copy(schemaVersion=2)else it})
            assertTrue(NetworkHost.bindFromCheckpoint(wrongCp,port=0,serverFactory=wrongCounting,runtimeFactories=actualFactories) is Result.Failure)
            assertEquals(0,wrongCounting.bindCalls)
            val invalidCounting=CountingServerFactory()
            val badCp=cp.copy(runtimeSnapshots=cp.runtimeSnapshots.map{if(it.typeId==EcsModeRuntime.TYPE)it.copy(payload="invalid ecs snapshot")else it})
            assertTrue(NetworkHost.bindFromCheckpoint(badCp,port=0,serverFactory=invalidCounting,runtimeFactories=actualFactories) is Result.Failure)
            assertEquals(0,invalidCounting.bindCalls)
            assertTrue(ScalarModeRuntime.restore("{\"counter\":1,\"counter\":2}") is Result.Failure)
            assertTrue(ScalarModeRuntime.restore("{\"counter\":2147483648}") is Result.Failure)
            assertTrue(ScalarModeRuntime.restore("{\"counter\":1} {}") is Result.Failure)

            var restoredEcs: EcsModeRuntime? = null
            var restoredScalar: ScalarModeRuntime? = null
            val factories = mapOf<String, PocketRuntimeCheckpointFactory>(
                EcsModeRuntime.TYPE to PocketRuntimeCheckpointFactory { snap -> EcsModeRuntime.restore(snap.payload).also { r -> if (r is Result.Success) restoredEcs = r.value } },
                ScalarModeRuntime.TYPE to PocketRuntimeCheckpointFactory { snap -> ScalarModeRuntime.restore(snap.payload).also { r -> if (r is Result.Success) restoredScalar = r.value } },
            )
            restored = NetworkHost.bindFromCheckpoint(cp, port = 0, reconnectGraceTicks = 100, runtimeFactories = factories).getOrThrow()
            val rh = restored!!
            assertNotNull(restoredEcs)
            assertNotNull(restoredScalar)
            assertEquals(3, restoredEcs!!.counterValue())
            assertEquals(12, restoredScalar!!.counterValue())
            assertEquals(cp, rh.captureCheckpoint().getOrThrow())
            assertEquals(originalEntity,restoredEcs!!.identity())

            val afterA = rh.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            val afterB = rh.pocketSnapshot("pocket-b")!!
            assertEquals(snapA.tick, afterA.tick)
            assertEquals(snapB.tick, afterB.tick)
            assertEquals(journalBefore,rh.readPocketEvents("default",1L,200).getOrThrow())

            val c1 = NetworkClient.connect("player-1", rh.port).getOrThrow(); rejoined += c1
            awaitCondition(message = "p1 admitted") { c1.poll(); rh.poll(); c1.ready && rh.readyPlayerIds.contains("player-1") }
            val c2 = NetworkClient.connect("player-2", rh.port).getOrThrow(); rejoined += c2
            awaitCondition(message = "p2 admitted") { c2.poll(); rh.poll(); c2.ready && rh.readyPlayerIds.contains("player-2") }
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, rh.playerLocation("player-1").pocketId)
            assertEquals("pocket-b", rh.playerLocation("player-2").pocketId)

            rh.requestPocketTurnStep("pocket-b").getOrThrow()
            rh.tick().getOrThrow() // A realtime + B scheduled
            assertEquals(4, restoredEcs!!.counterValue())
            assertEquals(13, restoredScalar!!.counterValue())
            val newEvents = rh.readPocketEvents("default",nextSeqBefore,200).getOrThrow().events
            assertTrue(newEvents.any { it.eventId == "ecs-${afterA.tick + 1}" && it.sourcePocketId == "default" })
            assertTrue(newEvents.any { it.eventId == "scalar-${afterB.tick + 1}" && it.sourcePocketId == "pocket-b" })
        } finally {
            clients.forEach { runCatching { it.close() } }
            rejoined.forEach { runCatching { it.close() } }
            runCatching { restored?.close() }
            runCatching { host.close() }
        }
    }

    @Test
    fun `mode host ecs is optional and headless configs are used`() {
        val hostA = ModeHost(InMemoryEventBus())
        val a = hostA.register(RuntimeModeConfig(RuntimeModeId("a"), tickEveryTicks = 1, backgroundTickEveryTicks = 1, ecsEnabled = true, renderPolicy = RenderPolicy.HEADLESS), activate = true)
        val hostB = ModeHost(InMemoryEventBus())
        val b = hostB.register(RuntimeModeConfig(RuntimeModeId("b"), tickEveryTicks = 1, backgroundTickEveryTicks = 1, ecsEnabled = false, renderPolicy = RenderPolicy.HEADLESS), activate = true)
        try {
            assertNotNull(a.world)
            assertNull(b.world)
            assertEquals(RenderPolicy.HEADLESS, a.config.renderPolicy)
            assertEquals(RenderPolicy.HEADLESS, b.config.renderPolicy)

            val ecs = EcsModeRuntime.create(0)
            val scalar = ScalarModeRuntime.create(0)
            try {
                val ecsPayload = ecs.captureCheckpointPayload().getOrThrow()
                val scalarPayload = scalar.captureCheckpointPayload().getOrThrow()
                assertTrue(ecsPayload.contains("\"entities\""))
                assertEquals("""{"counter":0}""", scalarPayload)

                val restoredScalar = ScalarModeRuntime.restore(scalarPayload).getOrThrow()
                val restoredEcs = EcsModeRuntime.restore(ecsPayload).getOrThrow()
                try {
                    assertEquals(0, restoredScalar.counterValue())
                    assertEquals(0, restoredEcs.counterValue())
                } finally {
                    restoredScalar.close()
                    restoredEcs.close()
                }
            } finally {
                ecs.close()
                scalar.close()
            }
        } finally {
            hostA.close()
            hostB.close()
        }
    }

}
