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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.oncraft.editor.data.EditorScenes
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.state.EditorUiState

/**
 * First Compose shell for the engine editor.
 *
 * Data is a read-only [EditorScene] snapshot. Interaction is local to this
 * window: transport, sliders and toggles do not start a tick, write a scene or
 * talk to the render bridge.
 */
@Composable
fun EditorApp(
    initialScene: EditorScene = EditorScenes.default,
    sceneCatalog: List<EditorScene> = EditorScenes.all,
) {
    val catalog = remember(sceneCatalog, initialScene) {
        (listOf(initialScene) + sceneCatalog).distinctBy { it.id }
    }
    var sceneId by remember { mutableStateOf(initialScene.id) }
    val scene = catalog.firstOrNull { it.id == sceneId } ?: initialScene
    val state = remember(sceneId) { EditorUiState(scene) }

    EditorTheme {
        Column(Modifier.fillMaxSize()) {
            EditorTopBar(
                scene = scene,
                catalog = catalog,
                dirtyCount = state.dirtyCount,
                transport = state.transport,
                buildState = state.buildState,
                onSceneSelected = { sceneId = it },
                onTransport = state::chooseTransport,
                onBuild = state::buildAndCook,
            )
            ThinDivider()
            Row(Modifier.weight(1f).fillMaxWidth()) {
                SceneTreePanel(
                    scene = scene,
                    state = state,
                    modifier = Modifier.width(232.dp),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(editorColors.line))
                ViewportPanel(
                    scene = scene,
                    state = state,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(editorColors.line))
                InspectorPanel(
                    scene = scene,
                    state = state,
                    modifier = Modifier.width(336.dp),
                )
            }
            BottomDock(scene = scene, state = state)
        }
    }
}
