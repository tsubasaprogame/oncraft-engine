package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PocketRuntimeCheckpointTest {

    private class CountingServerFactory(private val delegate: NetServerFactory = PlaintextNetTransportFactory) : NetServerFactory {
        var bindCalls: Int = 0
        override fun bind(port: Int, maxFrameBytes: Int): Result<FramedServer> { bindCalls++; return delegate.bind(port,maxFrameBytes) }
        override fun bind(bindAddress: InetAddress, port: Int, maxFrameBytes: Int): Result<FramedServer> {
            bindCalls += 1
            return delegate.bind(bindAddress, port, maxFrameBytes)
        }
    }

    @Test
    fun `v1 canonical encoding stays unchanged and runtimeSnapshots field is absent`() {
        val cp = minimalV1()
        val json = PocketHostCheckpointCodec.encode(cp).getOrThrow()

        val expected = """{"version":1,"hostTick":1,"seed":1,"maxPlayers":8,"defaultPocketId":"default","registryGeneration":0,"pockets":[{"pocketId":"default","localTick":1,"policy":{"mode":"REALTIME","cadenceTicks":1},"policyGeneration":0,"world":{"tick":1,"players":[]}}],"locations":[],"journal":{"nextSequence":1,"retained":[]}}"""
        assertEquals(expected, json)
        assertFalse(json.contains("runtimeSnapshots"))

        val decoded = PocketHostCheckpointCodec.decode(expected).getOrThrow()
        assertEquals(cp, decoded)
        assertEquals(PocketHostCheckpoint.VERSION, decoded.version)
        assertTrue(decoded.runtimeSnapshots.isEmpty())

        // previous strict roundtrip unchanged
        val roundtrip = PocketHostCheckpointCodec.decode(json).getOrThrow()
        assertEquals(json, PocketHostCheckpointCodec.encode(roundtrip).getOrThrow())
    }

    @Test
    fun `v2 runtime snapshots are canonical sorted and strict`() {
        val cp = twoPocketV2()
        val json = PocketHostCheckpointCodec.encode(cp).getOrThrow()
        assertTrue(json.contains("\"runtimeSnapshots\":["))
        // canonical sort by pocketId
        val defaultIdx = json.indexOf("\"pocketId\":\"default\"")
        val pocketBIdx = json.indexOf("\"pocketId\":\"pocket-b\"")
        assertTrue(defaultIdx >= 0 && pocketBIdx > defaultIdx)

        val decoded = PocketHostCheckpointCodec.decode(json).getOrThrow()
        assertEquals(2, decoded.version)
        assertEquals(listOf("default", "pocket-b"), decoded.runtimeSnapshots.map { it.pocketId })
        assertEquals(listOf("runtime.alpha", "runtime.beta"), decoded.runtimeSnapshots.map { it.typeId })
        assertEquals(listOf(1, 7), decoded.runtimeSnapshots.map { it.schemaVersion })
        assertEquals("Привет-世界-🧊", decoded.runtimeSnapshots[0].payload)
        assertEquals("{\"opaque\":true}", decoded.runtimeSnapshots[1].payload)
        assertEquals(json, PocketHostCheckpointCodec.encode(decoded).getOrThrow())
    }

    @Test
    fun `v2 allows one opted in pocket and no runtime for another`() {
        val cp = twoPocketV2().copy(
            runtimeSnapshots = listOf(
                PocketRuntimeCheckpointSnapshot("pocket-b", 0L, "runtime.only", 1, "ok"),
            ),
        )
        val decoded = PocketHostCheckpointCodec.decode(PocketHostCheckpointCodec.encode(cp).getOrThrow()).getOrThrow()
        assertEquals(listOf("pocket-b"), decoded.runtimeSnapshots.map { it.pocketId })
    }

    @Test
    fun `strict validation rejects invalid runtime snapshot cases`() {
        val base = twoPocketV2()

        assertInvalid(base.copy(version = 1)) // v1 with nonempty runtimeSnapshots
        assertInvalid(base.copy(runtimeSnapshots = emptyList())) // v2 requires non-empty
        assertInvalid(base.copy(runtimeSnapshots = base.runtimeSnapshots.reversed())) // out of order
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots.first(),base.runtimeSnapshots.first()))) // duplicate
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(pocketId = "unknown")))) // unknown pocket
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(localTick = 99L)))) // bad local tick
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(typeId = "Bad Id")))) // bad type id
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(schemaVersion = 0)))) // bad schema version
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(schemaVersion = 65536))))
        assertInvalid(base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(payload = "x".repeat(PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES + 1))))) // too big

        // A multibyte string can pass the char bound while exceeding UTF-8 bytes.
        assertInvalid(base.copy(runtimeSnapshots=listOf(base.runtimeSnapshots[0].copy(payload="é".repeat(32769)))))

        // Aggregate bound independent of per-payload bound: five valid 64KiB entries.
        val entries = (listOf("default","pocket-b","pocket-c","pocket-d","pocket-e")).map { id ->
            val old=base.pockets.firstOrNull{it.pocketId==id}
            old ?: PocketCheckpointEntry(id,0L,PocketTimePolicy.paused(),1L,NetworkWorldState(tick=0L,players=emptyList()))
        }
        val payload = "a".repeat(PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES)
        val snapshots=entries.map{PocketRuntimeCheckpointSnapshot(it.pocketId,it.localTick,"runtime.test",1,payload)}
        val expanded=base.copy(pockets=entries,runtimeSnapshots=snapshots.take(4))
        assertEquals(expanded,PocketHostCheckpointCodec.decode(PocketHostCheckpointCodec.encode(expanded).getOrThrow()).getOrThrow())
        assertInvalid(expanded.copy(runtimeSnapshots=snapshots))
        // Opaque control chars are valid but escaped JSON may exceed the *outer* 1MiB bound.
        val escaped=expanded.copy(runtimeSnapshots=expanded.runtimeSnapshots.map{it.copy(payload="\u0000".repeat(PocketHostCheckpoint.MAX_RUNTIME_PAYLOAD_BYTES))})
        assertIs<Result.Success<Unit>>(PocketHostCheckpointCodec.validate(escaped))
        assertInvalid(escaped)

        // unpaired surrogate
        val badSurrogate = base.copy(runtimeSnapshots = listOf(base.runtimeSnapshots[0].copy(payload = "\uD800")))
        assertInvalid(badSurrogate)
    }

    @Test
    fun `decode rejects malformed runtime snapshot json shapes`() {
        val v2 = PocketHostCheckpointCodec.encode(twoPocketV2()).getOrThrow()
        val mapper=com.fasterxml.jackson.databind.ObjectMapper()
        fun root()=mapper.readTree(v2) as com.fasterxml.jackson.databind.node.ObjectNode
        fun first(n:com.fasterxml.jackson.databind.node.ObjectNode)=n.get("runtimeSnapshots").get(0) as com.fasterxml.jackson.databind.node.ObjectNode
        fun reject(n:com.fasterxml.jackson.databind.node.ObjectNode){assertTrue(PocketHostCheckpointCodec.decode(mapper.writeValueAsString(n)) is Result.Failure)}
        reject(root().apply{putObject("runtimeSnapshots")})
        reject(root().apply{remove("runtimeSnapshots")})
        val v1 = PocketHostCheckpointCodec.encode(minimalV1()).getOrThrow()
        val v1WithRuntime = v1.removeSuffix("}") + ",\"runtimeSnapshots\":[]}"
        assertTrue(PocketHostCheckpointCodec.decode(v1WithRuntime) is Result.Failure)
        reject(root().apply{first(this).put("extra",1)})
        reject(root().apply{first(this).remove("schemaVersion")})
        reject(root().apply{first(this).put("payload",1)})
        reject(root().apply{first(this).put("schemaVersion","1")})
        assertTrue(PocketHostCheckpointCodec.decode(v2+"{}") is Result.Failure)
        assertTrue(PocketHostCheckpointCodec.decode(v2.replaceFirst("\"version\":2","\"version\":2,\"version\":2")) is Result.Failure)
    }

    @Test
    fun `bindFromCheckpoint rejects v2 runtime snapshots when factory is missing before listener bind`() {
        val counting = CountingServerFactory()
        val cp = twoPocketV2()
        val result = NetworkHost.bindFromCheckpoint(cp, port = 0, serverFactory = counting) // no runtimeFactories
        assertTrue(result is Result.Failure)
        assertEquals(0, counting.bindCalls, "listener must not bind before missing-factory rejection")
    }

    private fun minimalV1(): PocketHostCheckpoint = PocketHostCheckpoint(
        version = PocketHostCheckpoint.VERSION,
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
                world = NetworkWorldState(tick = 1L, players = emptyList()),
            ),
        ),
        locations = emptyList(),
        journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
    )

    private fun twoPocketV2(): PocketHostCheckpoint = PocketHostCheckpoint(
        version = PocketHostCheckpoint.VERSION_WITH_RUNTIMES,
        hostTick = 5L,
        seed = 7L,
        maxPlayers = 8,
        defaultPocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
        registryGeneration = 2L,
        pockets = listOf(
            PocketCheckpointEntry(
                pocketId = "pocket-b",
                localTick = 0L,
                policy = PocketTimePolicy.paused(),
                policyGeneration = 1L,
                world = NetworkWorldState(tick = 0L, players = emptyList()),
            ),
            PocketCheckpointEntry(
                pocketId = PlayerLocationRegistry.DEFAULT_POCKET_ID,
                localTick = 1L,
                policy = PocketTimePolicy.REALTIME,
                policyGeneration = 0L,
                world = NetworkWorldState(tick = 1L, players = emptyList()),
            ),
        ).sortedBy { it.pocketId },
        locations = emptyList(),
        journal = JournalCheckpoint(nextSequence = 1L, retained = emptyList()),
        runtimeSnapshots = listOf(
            PocketRuntimeCheckpointSnapshot("default", 1L, "runtime.alpha", 1, "Привет-世界-🧊"),
            PocketRuntimeCheckpointSnapshot("pocket-b", 0L, "runtime.beta", 7, "{\"opaque\":true}"),
        ),
    )

    private fun assertInvalid(cp: PocketHostCheckpoint) {
        val result = PocketHostCheckpointCodec.encode(cp)
        assertIs<Result.Failure>(result)
    }

}
