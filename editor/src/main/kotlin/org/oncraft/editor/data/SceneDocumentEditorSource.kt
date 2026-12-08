package org.oncraft.editor.data

import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.oncraft.core.errors.Result
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService

/**
 * Read-only source for a versioned [SceneDocument].
 *
 * Loading happens on one daemon worker; the UI thread never touches the file
 * system. Errors are published as [EditorSourceEvent.Log] plus
 * [EditorConnectionState.ERROR], never as an exception. There is deliberately
 * no save/write method: this source can only read a document.
 *
 * [scenePath] defaults to the bundled demo scene under
 * `editor/src/main/resources/scenes/`. A project can point the editor at
 * another document with the `oncraft.editor.scene` system property or
 * environment variable.
 */
class SceneDocumentEditorSource(
    private val scenePath: Path? = null,
    private val service: SceneDocumentService = SceneDocumentService(),
    private val mapper: SceneDocumentMapper = SceneDocumentMapper(),
    private val bundledResource: String = DEFAULT_SCENE_RESOURCE,
) : EditorSceneSource {

    override val mode: EditorSourceMode = EditorSourceMode.SCENE

    private val _state = MutableStateFlow(
        EditorSourceState(
            status = EditorSourceStatus(
                mode = EditorSourceMode.SCENE,
                connection = EditorConnectionState.DISCONNECTED,
                detail = "scene source idle",
            ),
        ),
    )

    override val state: StateFlow<EditorSourceState> = _state

    // No replay: the shell subscribes before start. Keeping the current status
    // in a StateFlow means a late UI always sees the terminal load result.
    private val _events = MutableSharedFlow<EditorSourceEvent>(
        replay = 0,
        extraBufferCapacity = 32,
    )

    override val events: SharedFlow<EditorSourceEvent> = _events

    private val running = AtomicBoolean(false)

    @Volatile
    private var worker: Thread? = null

    override fun start() {
        if (!running.compareAndSet(false, true)) return
        updateStatus(
            connection = EditorConnectionState.CONNECTING,
            detail = "loading scene document",
        )
        log(ConsoleLevel.INFO, "scene source: loading $label")
        worker = thread(isDaemon = true, name = "editor-scene-source") { load() }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        worker?.interrupt()
        worker?.join(STOP_JOIN_MILLIS)
        worker = null
        _state.value = _state.value.copy(
            status = _state.value.status.copy(
                connection = EditorConnectionState.DISCONNECTED,
                detail = "stopped",
            ),
        )
    }

    private data class LoadedScene(
        val document: SceneDocument,
        val path: Path?,
        val readOnlyReason: String?,
    )

    private fun load() {
        try {
            when (val result = loadDocument()) {
                is Result.Success -> publish(result.value)
                is Result.Failure -> fail(result.error.message ?: result.error.javaClass.simpleName)
            }
        } catch (_: InterruptedException) {
            // stop() interrupted the worker; stop() owns the terminal status.
        } catch (error: Exception) {
            fail(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun loadDocument(): Result<LoadedScene> {
        // An explicitly configured path is the only potentially writable scene.
        scenePath?.let { explicit ->
            return service.load(explicit).map { document ->
                LoadedScene(document, explicit, readOnlyReason = null)
            }
        }

        val bundled = bundledScenePath()
        if (bundled != null) {
            return service.load(bundled).map { document ->
                LoadedScene(document, path = null, readOnlyReason = BUNDLED_READ_ONLY_REASON)
            }
        }

        // Packaged jars have no file path for a classpath resource. Decode the
        // bundled text instead of extracting a temporary file (no writes).
        val text = readBundledText()
            ?: return Result.Failure(
                org.oncraft.core.errors.OnCraftError.SourceError(
                    "Bundled scene not found: $bundledResource",
                ),
            )
        return service.decode(text).map { document ->
            LoadedScene(document, path = null, readOnlyReason = BUNDLED_READ_ONLY_REASON)
        }
    }

    private fun publish(loaded: LoadedScene) {
        if (!running.get()) return
        val document = loaded.document
        val scene = mapper.map(document, label)
        val editable = loaded.readOnlyReason == null
        _state.value = EditorSourceState(
            status = EditorSourceStatus(
                mode = EditorSourceMode.SCENE,
                connection = EditorConnectionState.CONNECTED,
                detail = "scene ${document.id} · ${document.entities.size} entities · " +
                    if (editable) "editable" else "read-only",
            ),
            scene = scene,
            document = document,
            documentPath = loaded.path,
            readOnlyReason = loaded.readOnlyReason,
        )
        log(
            ConsoleLevel.INFO,
            "scene loaded — ${document.name.ifBlank { document.id }} · " +
                "${document.entities.size} entities · $label" +
                if (editable) " · editable" else " · read-only",
        )
    }

    private fun fail(message: String) {
        if (!running.get()) return
        _state.value = _state.value.copy(
            status = _state.value.status.copy(
                connection = EditorConnectionState.ERROR,
                detail = "scene load failed",
            ),
        )
        log(ConsoleLevel.ERROR, "scene load failed — $message")
    }

    private fun updateStatus(connection: EditorConnectionState, detail: String) {
        _state.value = _state.value.copy(
            status = _state.value.status.copy(
                connection = connection,
                detail = detail,
            ),
        )
    }

    private fun log(level: ConsoleLevel, message: String) {
        _events.tryEmit(EditorSourceEvent.Log(level, message))
    }

    private val label: String
        get() = scenePath?.fileName?.toString() ?: bundledResource

    private fun bundledScenePath(): Path? = defaultScenePath(bundledResource)

    private fun readBundledText(): String? {
        val stream = SceneDocumentEditorSource::class.java
            .getResourceAsStream("/$bundledResource")
            ?: return null
        return stream.use { it.reader(Charsets.UTF_8).readText() }
    }

    companion object {
        const val DEFAULT_SCENE_RESOURCE: String = "scenes/verdant-basin.scene.json"

        /** Shown wherever Save is disabled for the bundled resource. */
        const val BUNDLED_READ_ONLY_REASON: String =
            "bundled classpath scene is read-only — open a scene file to save"

        private const val STOP_JOIN_MILLIS = 500L

        /** Resolve a classpath resource to a file path when running from a directory. */
        fun defaultScenePath(resource: String = DEFAULT_SCENE_RESOURCE): Path? {
            val url = SceneDocumentEditorSource::class.java.getResource("/$resource")
                ?: return null
            if (url.protocol != "file") return null
            return runCatching { Path.of(url.toURI()) }.getOrNull()
        }

        /**
         * `oncraft.editor.scene` may be supplied as a JVM system property or an
         * environment variable. The system property wins when both are set.
         */
        fun scenePathFrom(property: String?, environment: String?): Path? {
            val raw = property?.takeIf { it.isNotBlank() }
                ?: environment?.takeIf { it.isNotBlank() }
                ?: return null
            return runCatching { Path.of(raw) }.getOrNull()
        }

        fun scenePathFromEnvironment(): Path? = scenePathFrom(
            property = System.getProperty("oncraft.editor.scene"),
            environment = System.getenv("oncraft.editor.scene"),
        )
    }
}
