package org.oncraft.render.bridge

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderIronYardMesh
import org.oncraft.render.api.RenderIronYardScene
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RenderTcpServerMergeTest {
    private fun snapshot(tick: Long) = RenderSnapshot(
        sequence = tick,
        tick = tick,
        systemId = "iron-yard",
        worldPhase = RenderWorldPhase.RESOLVING,
        ships = emptyList(),
        bodies = emptyList(),
        ironYardScene = RenderIronYardScene(
            meshes = listOf(
                RenderIronYardMesh(
                    id = 42,
                    objectIndex = -1,
                    positions = listOf(tick.toDouble()),
                    // Padding keeps Jackson serialization slower than the publish loop,
                    // so the single-slot pending queue really coalesces publishes.
                    indices = List(8000) { 0 },
                ),
            ),
        ),
    )

    @Test
    fun `mergePendingSnapshots prevents token loss during real TCP coalescing`() {
        val mergeCalls = AtomicInteger(0)
        val clientConnected = CountDownLatch(1)
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            disconnectedAckRetention = 16,
            deltaEnabled = false,
            protocolMode = RenderProtocolMode.JSON,
            statsSink = {},
            onClientConnected = { clientConnected.countDown() },
            mergePendingSnapshots = { p, n ->
                mergeCalls.incrementAndGet()
                val pm = p.ironYardScene?.meshes.orEmpty().firstOrNull()
                val ns = n.ironYardScene ?: return@RenderTcpServer n
                if (pm == null || ns.meshes.isEmpty()) {
                    n
                } else {
                    val mergedMeshes = ns.meshes.map { m ->
                        if (m.id == pm.id) {
                            m.copy(positions = (m.positions + pm.positions).distinct().sorted())
                        } else {
                            m
                        }
                    }
                    n.copy(ironYardScene = ns.copy(meshes = mergedMeshes))
                }
            },
        )
        server.start()
        val socket = Socket()
        try {
            socket.connect(java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort))
            assertTrue(clientConnected.await(5, TimeUnit.SECONDS), "server did not accept the client in time")
            socket.soTimeout = 1_000
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))

            val totalPublished = 300L
            for (k in 1L..totalPublished) {
                server.publish(snapshot(k))
            }

            // Collect every delivered snapshot that arrived within a quiet window.
            val seenTokens = sortedSetOf<Double>()
            val seenTicks = sortedSetOf<Long>()
            var maxTick = 0L
            val deadline = System.nanoTime() + 5_000_000_000L
            var lastReadAt = System.nanoTime()
            while (System.nanoTime() < deadline) {
                try {
                    val line = reader.readLine() ?: break
                    lastReadAt = System.nanoTime()
                    when (val msg = RenderJson.decodeServerMessage(line)) {
                        is RenderSnapshot -> {
                            seenTicks += msg.tick
                            maxTick = maxOf(maxTick, msg.tick)
                            for (m in msg.ironYardScene?.meshes.orEmpty()) {
                                seenTokens.addAll(m.positions)
                            }
                            // Tokens only ever accumulate in pending merges: no later stream
                            // position can introduce a token for a tick <= msg.tick.
                            val expectedHere = (1L..msg.tick).map { it.toDouble() }.toSet()
                            assertEquals(expectedHere, seenTokens.toSet(), "tokens missing at delivered tick ${msg.tick}")
                            if (maxTick >= totalPublished) break
                        }
                        else -> Unit
                    }
                } catch (e: java.net.SocketTimeoutException) {
                    if (System.nanoTime() - lastReadAt > 600_000_000L && seenTicks.isNotEmpty()) break
                }
            }

            assertTrue(mergeCalls.get() > 0, "coalescing actually invoked the merger (writer kept up without coalescing)")
            assertTrue(seenTicks.size < totalPublished.toInt(), "client skipped ticks due to coalescing (got ${seenTicks.size} of $totalPublished)")
            assertEquals(totalPublished, maxTick, "final published tick must be delivered")
            // Core invariant: every token published at tick <= maxTick reached the client either
            // in its own snapshot or carried by a merged later snapshot. Zero gaps allowed.
            val expected = (1L..maxTick).map { it.toDouble() }.toSet()
            assertEquals(expected, seenTokens.toSet(), "no published token lost to coalescing up to maxTick=$maxTick")
        } finally {
            runCatching { socket.close() }
            server.close()
        }
    }
}
