package org.oncraft.editor.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.EditorScene

/**
 * Demo snapshot source for the prototype shell.
 *
 * It is deliberately local: selecting a scene only swaps the in-memory
 * [EditorScene] and never touches FlightSession, scene files or the render
 * bridge. The demo flag on each scene keeps the UI labelled as prototype data.
 */
class DemoEditorSource(
    scenes: List<EditorScene>,
    initialSceneId: String = scenes.firstOrNull()?.id.orEmpty(),
) : EditorSceneSource {

    private val byId = scenes.associateBy { it.id }

    override val mode: EditorSourceMode = EditorSourceMode.DEMO

    private val _state = MutableStateFlow(
        EditorSourceState(
            status = EditorSourceStatus(
                mode = EditorSourceMode.DEMO,
                connection = EditorConnectionState.CONNECTED,
                detail = "demo data — not bound to FlightSession",
            ),
            scene = byId[initialSceneId] ?: scenes.firstOrNull(),
        ),
    )

    override val state: StateFlow<EditorSourceState> = _state

    private val _events = MutableSharedFlow<EditorSourceEvent>(
        replay = 16,
        extraBufferCapacity = 16,
    )

    override val events: SharedFlow<EditorSourceEvent> = _events

    /** Select one of the demo scenes. Unknown ids are ignored. */
    fun select(sceneId: String) {
        val scene = byId[sceneId] ?: return
        _state.value = EditorSourceState(
            status = _state.value.status,
            scene = scene,
        )
        _events.tryEmit(EditorSourceEvent.Log(ConsoleLevel.INFO, "demo scene selected — ${scene.name} (read-only)"))
    }

    // Demo data is already present; there is no worker to start or stop.
    override fun start() = Unit

    override fun stop() = Unit
}
