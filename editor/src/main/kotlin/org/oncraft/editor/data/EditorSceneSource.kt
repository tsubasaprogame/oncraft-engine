package org.oncraft.editor.data

import java.nio.file.Path
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.EditorScene
import org.oncraft.scene.model.SceneDocument

/** Where the current editor snapshot came from. */
enum class EditorSourceMode { DEMO, SCENE, LIVE }

/** Connection state of a live source; demo snapshots are always connected. */
enum class EditorConnectionState {
    /** No live source was supplied at all. */
    UNBOUND,
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

/**
 * Observable source status for the top bar, inspector and viewport.
 *
 * [detail] is a short human-readable line. [sequence] and [tick] are kept as
 * nullable values: a demo scene or a not-yet-connected live source has neither.
 */
data class EditorSourceStatus(
    val mode: EditorSourceMode,
    val connection: EditorConnectionState,
    val detail: String,
    val sequence: Long? = null,
    val tick: Long? = null,
)

/**
 * An editor snapshot plus the status of the source that produced it.
 *
 * [document] is the immutable authoring document behind a SCENE snapshot. It is
 * exposed for the edit session; this source still has no write API. Demo/live
 * sources leave it null.
 *
 * [documentPath] is set only when the document was loaded from an explicitly
 * configured file. The bundled classpath scene has no path so it can never be
 * saved in place; [readOnlyReason] carries that explanation to the UI.
 */
data class EditorSourceState(
    val status: EditorSourceStatus,
    val scene: EditorScene? = null,
    val document: SceneDocument? = null,
    val documentPath: Path? = null,
    val readOnlyReason: String? = null,
)

/** Console events emitted by a source. They never mutate the scene. */
sealed interface EditorSourceEvent {
    data class Log(
        val level: ConsoleLevel,
        val message: String,
    ) : EditorSourceEvent
}

/**
 * Read-only boundary between the editor shell and a scene provider.
 *
 * Implementations expose snapshots and status through flows only: there is no
 * command, edit or scene-write method here. [start] is non-blocking and [stop]
 * must release any background worker or socket.
 */
interface EditorSceneSource : AutoCloseable {
    val mode: EditorSourceMode
    val state: StateFlow<EditorSourceState>
    val events: SharedFlow<EditorSourceEvent>

    fun start()

    fun stop()

    override fun close() = stop()
}
