package org.oncraft.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.oncraft.editor.data.DemoEditorSource
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSceneSource
import org.oncraft.editor.data.EditorSourceEvent
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceState
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.data.EditorScenes
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.state.EditorUiState

/**
 * First Compose shell for the engine editor.
 *
 * Data is a read-only [EditorScene] snapshot. Demo mode is local demo data;
 * live mode consumes the render contract through [EditorSceneSource] and never
 * writes back. Interaction stays window-local: transport, sliders and toggles
 * do not start a tick, write a scene or send a render command.
 */
@Composable
fun EditorApp(
    initialScene: EditorScene = EditorScenes.default,
    sceneCatalog: List<EditorScene> = EditorScenes.all,
    liveSource: EditorSceneSource? = null,
    initialMode: EditorSourceMode = if (initialScene.demo) EditorSourceMode.DEMO else EditorSourceMode.LIVE,
) {
    val catalog = remember(sceneCatalog, initialScene) {
        (listOf(initialScene) + sceneCatalog).distinctBy { it.id }
    }
    val demoSource = remember(catalog, initialScene) {
        DemoEditorSource(
            scenes = catalog,
            initialSceneId = catalog.firstOrNull { it.demo }?.id ?: initialScene.id,
        )
    }
    val placeholderLiveScene = remember(initialScene) {
        if (initialScene.demo) {
            // The live console owns connection/protocol lines; do not seed it
            // with the demo unbound warning.
            EditorScenes.unboundScene.copy(console = emptyList())
        } else {
            initialScene
        }
    }
    val fallbackLiveState = remember(placeholderLiveScene) {
        MutableStateFlow(
            EditorSourceState(
                status = EditorSourceStatus(
                    mode = EditorSourceMode.LIVE,
                    connection = EditorConnectionState.UNBOUND,
                    detail = "no live source attached",
                ),
                scene = placeholderLiveScene,
            ),
        )
    }

    var mode by remember { mutableStateOf(initialMode) }
    val demoState by demoSource.state.collectAsState()
    val liveFlow = liveSource?.state ?: fallbackLiveState
    val liveState by liveFlow.collectAsState()

    val isDemo = mode == EditorSourceMode.DEMO
    val sourceState = if (isDemo) demoState else liveState
    val sourceStatus = sourceState.status

    val demoScene = demoState.scene ?: catalog.firstOrNull() ?: initialScene
    val demoUiState = remember(demoScene.id) { EditorUiState(demoScene) }
    val liveUiState = remember { EditorUiState(placeholderLiveScene) }
    val liveScene = liveState.scene
    LaunchedEffect(liveScene) {
        liveScene?.let(liveUiState::applyScene)
    }
    val state = if (isDemo) demoUiState else liveUiState

    LaunchedEffect(liveSource, mode) {
        if (mode == EditorSourceMode.LIVE && liveSource != null) {
            try {
                coroutineScope {
                    // Subscribe before start so immediate connect errors reach
                    // the console; the source itself keeps no replay buffer.
                    val collector = launch {
                        liveSource.events.collect { event ->
                            if (event is EditorSourceEvent.Log) {
                                liveUiState.appendConsole(event.level, event.message)
                            }
                        }
                    }
                    liveSource.start()
                    collector.join()
                }
            } finally {
                liveSource.stop()
            }
        }
    }
    DisposableEffect(liveSource) {
        onDispose { liveSource?.close() }
    }

    EditorTheme {
        Column(Modifier.fillMaxSize()) {
            EditorTopBar(
                scene = state.scene,
                catalog = if (isDemo) catalog else listOf(state.scene),
                sourceMode = mode,
                sourceStatus = sourceStatus,
                dirtyCount = state.dirtyCount,
                transport = state.transport,
                buildState = state.buildState,
                onSceneSelected = demoSource::select,
                onSourceSelected = { mode = it },
                onTransport = state::chooseTransport,
                onBuild = state::buildAndCook,
            )
            ThinDivider()
            Row(Modifier.weight(1f).fillMaxWidth()) {
                SceneTreePanel(
                    scene = state.scene,
                    state = state,
                    sourceStatus = sourceStatus,
                    modifier = Modifier.width(232.dp),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(editorColors.line))
                ViewportPanel(
                    scene = state.scene,
                    state = state,
                    sourceStatus = sourceStatus,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(editorColors.line))
                InspectorPanel(
                    scene = state.scene,
                    state = state,
                    sourceStatus = sourceStatus,
                    modifier = Modifier.width(336.dp),
                )
            }
            BottomDock(scene = state.scene, state = state)
        }
    }
}
