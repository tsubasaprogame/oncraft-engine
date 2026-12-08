package org.oncraft.editor.data

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.editor.model.ConsoleLevel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SceneDocumentEditorSourceTest {

    @Test
    fun `bundled scene loads through the public scene service`() {
        val source = SceneDocumentEditorSource()

        source.start()
        try {
            val scene = awaitScene(source)
            assertEquals(EditorSourceMode.SCENE, source.mode)
            assertEquals("verdant-basin", scene.id)
            assertEquals("Verdant Basin", scene.name)
            assertFalse(scene.demo)
            assertNotNull(scene.node("terrain"))
            assertNotNull(scene.node("entities/player-start"))
            assertEquals(EditorConnectionState.CONNECTED, source.state.value.status.connection)
            assertTrue(source.state.value.status.detail.contains("read-only"))
        } finally {
            source.stop()
        }

        assertEquals("stopped", source.state.value.status.detail)
        assertEquals(EditorConnectionState.DISCONNECTED, source.state.value.status.connection)
    }

    @Test
    fun `loading the demo scene never modifies the file`() {
        val path = SceneDocumentEditorSource.defaultScenePath()
            ?: error("bundled scene resource is not on the test classpath")
        val beforeBytes = Files.readAllBytes(path)
        val beforeModified = Files.getLastModifiedTime(path)

        val source = SceneDocumentEditorSource(path)
        source.start()
        try {
            awaitScene(source)
        } finally {
            source.stop()
            source.close()
        }

        assertContentEquals(beforeBytes, Files.readAllBytes(path))
        assertEquals(beforeModified, Files.getLastModifiedTime(path))
        assertFalse(Files.exists(path.resolveSibling(path.fileName.toString() + ".tmp")))
    }

    @Test
    fun `invalid scene reports error state and console log instead of throwing`() {
        val dir = Files.createTempDirectory("editor-scene-invalid")
        try {
            val path = dir.resolve("broken.scene.json")
            Files.writeString(path, "{ this is not json")
            val source = SceneDocumentEditorSource(path)

            try {
                val log = runBlocking {
                    val event = async(start = CoroutineStart.UNDISPATCHED) {
                        source.events.filterIsInstance<EditorSourceEvent.Log>()
                            .first { it.level == ConsoleLevel.ERROR }
                    }
                    source.start()
                    withTimeout(5_000) { event.await() }
                }

                assertTrue(log.message.contains("scene load failed", ignoreCase = true))
                assertTrue(log.message.contains("parse", ignoreCase = true))
                assertEquals(EditorConnectionState.ERROR, source.state.value.status.connection)
                assertEquals("scene load failed", source.state.value.status.detail)
                assertNull(source.state.value.scene)
            } finally {
                source.stop()
            }
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `missing file reports error state and console log`() {
        val dir = Files.createTempDirectory("editor-scene-missing")
        try {
            val source = SceneDocumentEditorSource(dir.resolve("absent.scene.json"))
            try {
                val log = runBlocking {
                    val event = async(start = CoroutineStart.UNDISPATCHED) {
                        source.events.filterIsInstance<EditorSourceEvent.Log>()
                            .first { it.level == ConsoleLevel.ERROR }
                    }
                    source.start()
                    withTimeout(5_000) { event.await() }
                }

                assertTrue(log.message.contains("not found", ignoreCase = true))
                assertEquals(EditorConnectionState.ERROR, source.state.value.status.connection)
                assertNull(source.state.value.scene)
            } finally {
                source.stop()
            }
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `future scene version reports error state and console log`() {
        val dir = Files.createTempDirectory("editor-scene-future")
        try {
            val path = dir.resolve("future.scene.json")
            Files.writeString(path, """{"version": 2, "id": "future"}""")
            val source = SceneDocumentEditorSource(path)

            try {
                val log = runBlocking {
                    val event = async(start = CoroutineStart.UNDISPATCHED) {
                        source.events.filterIsInstance<EditorSourceEvent.Log>()
                            .first { it.level == ConsoleLevel.ERROR }
                    }
                    source.start()
                    withTimeout(5_000) { event.await() }
                }

                assertTrue(log.message.contains("future version: 2", ignoreCase = true))
                assertEquals(EditorConnectionState.ERROR, source.state.value.status.connection)
                assertNull(source.state.value.scene)
            } finally {
                source.stop()
            }
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `scene source has no save or write api`() {
        val names = SceneDocumentEditorSource::class.java.declaredMethods.map { it.name.lowercase() }

        assertTrue(
            names.none { it.contains("save") || it.contains("write") },
            "scene source must stay read-only: $names",
        )
        assertTrue(
            SceneDocumentEditorSource::class.java.methods
                .map { it.name.lowercase() }
                .none { it.contains("save") || it.contains("write") },
        )
    }

    @Test
    fun `environment or property can point at another scene file`() {
        assertEquals(
            Path.of("custom/other.scene.json"),
            SceneDocumentEditorSource.scenePathFrom("custom/other.scene.json", null),
        )
        assertEquals(
            Path.of("env/other.scene.json"),
            SceneDocumentEditorSource.scenePathFrom(null, "env/other.scene.json"),
        )
        assertEquals(
            Path.of("property-wins.scene.json"),
            SceneDocumentEditorSource.scenePathFrom("property-wins.scene.json", "env-loses.scene.json"),
        )
        assertNull(SceneDocumentEditorSource.scenePathFrom(null, null))
        assertNull(SceneDocumentEditorSource.scenePathFrom("  ", "  "))
    }

    private fun awaitScene(
        source: SceneDocumentEditorSource,
        timeoutSeconds: Long = 5,
    ) = awaitValue(timeoutSeconds) { source.state.value.scene }

    private fun <T : Any> awaitValue(timeoutSeconds: Long, read: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            Thread.sleep(5)
        }
        error("Timed out waiting for scene source state")
    }

    private fun assertContentEquals(expected: ByteArray, actual: ByteArray) {
        assertTrue(expected.contentEquals(actual), "scene file bytes changed during a read-only load")
    }

    private fun deleteRecursively(dir: Path) {
        Files.walk(dir).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { path ->
                runCatching { Files.deleteIfExists(path) }
            }
        }
    }
}
