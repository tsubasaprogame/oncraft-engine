package org.oncraft.editor.data

import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.jupiter.api.Test
import org.oncraft.editor.model.EditorScene
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShipDelta
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveEditorSourceTest {

    @Test
    fun `snapshot maps live scene and stop closes the feed`() {
        val feed = FakeFeed { handler -> handler.onMessage(snapshot(sequence = 1, hull = 84)) }
        val source = LiveEditorSource(FakeFactory(listOf(feed)), reconnectDelayMs = 5)

        source.start()
        try {
            val scene = awaitScene(source) { it.stats.sequence == "1" }
            assertEquals(EditorSourceMode.LIVE, source.mode)
            assertFalse(scene.demo)
            assertEquals(84, hull(scene))
            assertEquals(EditorConnectionState.CONNECTED, source.state.value.status.connection)
        } finally {
            source.stop()
        }

        assertTrue(feed.closed, "stop must close the active feed")
        assertEquals("stopped", source.state.value.status.detail)
    }

    @Test
    fun `delta updates the scene from the last full snapshot`() {
        val feed = FakeFeed { handler ->
            handler.onMessage(snapshot(sequence = 1, tick = 100, hull = 84))
            handler.onMessage(
                RenderSnapshotDelta(
                    sequence = 2,
                    baseSequence = 1,
                    tick = 140,
                    ships = listOf(
                        RenderShipDelta(
                            id = "player",
                            hullHp = 42,
                            position = RenderPoint(9f, 8f),
                        ),
                    ),
                ),
            )
        }
        val source = LiveEditorSource(FakeFactory(listOf(feed)), reconnectDelayMs = 5)

        source.start()
        try {
            val scene = awaitScene(source) { it.stats.sequence == "2" }
            assertEquals("2", scene.stats.sequence)
            assertEquals("140", scene.stats.tick)
            assertEquals(42, hull(scene))
            assertEquals(
                "9.00, 8.00",
                scene.node("ship:player")?.properties?.first { it.label == "Position" }?.value,
            )
        } finally {
            source.stop()
        }
    }

    @Test
    fun `dropped connection reconnects and publishes the next snapshot`() {
        val first = FakeFeed(block = false) { handler ->
            handler.onMessage(snapshot(sequence = 1, hull = 84))
        }
        val second = FakeFeed { handler ->
            handler.onMessage(snapshot(sequence = 2, hull = 17))
        }
        val factory = FakeFactory(listOf(first, second))
        val source = LiveEditorSource(factory, reconnectDelayMs = 5)

        source.start()
        try {
            val scene = awaitScene(source) { it.stats.sequence == "2" }
            assertEquals(17, hull(scene))
            assertTrue(factory.openCount >= 2, "source must open a second connection")
            assertEquals(EditorConnectionState.CONNECTED, source.state.value.status.connection)
            assertTrue(first.closed)
        } finally {
            source.stop()
        }
    }

    @Test
    fun `protocol error is visible in status`() {
        val feed = FakeFeed { handler ->
            handler.onProtocolError(
                RenderProtocolError(code = "INCOMPATIBLE_SCHEMA", message = "Expected 1 but received 9"),
            )
        }
        val source = LiveEditorSource(FakeFactory(listOf(feed)), reconnectDelayMs = 5)

        source.start()
        try {
            assertTrue(feed.scriptDone.await(5, TimeUnit.SECONDS), "fake feed did not run")
            assertEquals(
                EditorConnectionState.ERROR,
                source.state.value.status.connection,
            )
            assertTrue(source.state.value.status.detail.contains("INCOMPATIBLE_SCHEMA"))
        } finally {
            source.stop()
        }
    }

    @Test
    fun `render contract feed never writes back to the bridge`() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val wrote = CountDownLatch(1)
        val noClientBytes = CompletableFuture<Boolean>()
        val serverThread = thread(isDaemon = true, name = "editor-readonly-test-server") {
            server.accept().use { socket ->
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                writer.write(RenderJson.encode(snapshot(sequence = 1, hull = 84)))
                writer.newLine()
                writer.flush()
                wrote.countDown()

                socket.soTimeout = 400
                val read = runCatching { socket.inputStream.read() }
                val error = read.exceptionOrNull()
                noClientBytes.complete(read.isFailure && error is SocketTimeoutException)
            }
        }
        val source = LiveEditorSource(
            feedFactory = RenderContractFeedFactory(server.localPort),
            reconnectDelayMs = 20,
        )

        try {
            source.start()
            assertTrue(wrote.await(5, TimeUnit.SECONDS), "test server did not accept the editor")
            awaitScene(source) { it.stats.sequence == "1" }
            assertTrue(
                noClientBytes.get(5, TimeUnit.SECONDS),
                "the editor sent bytes back to the render bridge",
            )
        } finally {
            source.stop()
            runCatching { server.close() }
            serverThread.join(1_000)
        }
    }

    @Test
    fun `demo source keeps the prototype scenes and selection`() {
        val source = DemoEditorSource(EditorScenesForTest.scenes, initialSceneId = "verdant-basin")

        assertEquals(EditorSourceMode.DEMO, source.mode)
        assertEquals("Verdant Basin", source.state.value.scene?.name)
        assertEquals(EditorConnectionState.CONNECTED, source.state.value.status.connection)

        source.select("coastal-ridge")

        assertEquals("Coastal Ridge", source.state.value.scene?.name)
        assertTrue(source.state.value.scene?.demo == true)
        source.start()
        source.stop()
        source.close()
    }

    private fun hull(scene: EditorScene): Int? =
        scene.node("ship:player")
            ?.properties
            ?.firstOrNull { it.label == "Hull" }
            ?.value
            ?.substringBefore(" /")
            ?.toIntOrNull()

    private fun snapshot(sequence: Long, tick: Long = 100, hull: Int = 100) = RenderSnapshot(
        sequence = sequence,
        tick = tick,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = RenderPoint(1f, 2f),
                heading = 0.0,
                speed = 1.0,
                hullHp = hull,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "scout",
            ),
        ),
        bodies = emptyList(),
    )

    private fun awaitScene(source: LiveEditorSource, predicate: (EditorScene) -> Boolean): EditorScene =
        awaitValue {
            source.state.value.scene?.takeIf(predicate)
        }

    private fun <T : Any> awaitValue(read: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            Thread.sleep(5)
        }
        error("Timed out waiting for live source state")
    }

    private class FakeFeed(
        private val block: Boolean = true,
        private val script: (LiveSnapshotHandler) -> Unit,
    ) : LiveSnapshotFeed {
        val scriptDone = CountDownLatch(1)

        @Volatile
        var closed = false
            private set

        override fun read(handler: LiveSnapshotHandler) {
            try {
                script(handler)
            } finally {
                scriptDone.countDown()
            }
            if (block) {
                while (!closed) {
                    Thread.sleep(5)
                }
            }
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeFactory(
        private val feeds: List<LiveSnapshotFeed>,
    ) : LiveSnapshotFeedFactory {
        private val opened = AtomicInteger()

        val openCount: Int get() = opened.get()

        override fun open(): LiveSnapshotFeed {
            val index = opened.getAndIncrement()
            return feeds.getOrElse(index) { feeds.last() }
        }
    }
}

/** Minimal demo catalog for source tests. */
private object EditorScenesForTest {
    val scenes: List<EditorScene> = EditorScenes.all
}
