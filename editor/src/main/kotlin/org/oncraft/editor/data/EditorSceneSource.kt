package org.oncraft.editor.data

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.EditorScene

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

/** A read-only editor snapshot plus the status of the source that produced it. */
data class EditorSourceState(
    val status: EditorSourceStatus,
    val scene: EditorScene? = null,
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
