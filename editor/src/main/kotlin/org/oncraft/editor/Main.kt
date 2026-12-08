package org.oncraft.editor

import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.oncraft.editor.data.EDITOR_RENDER_PORT
import org.oncraft.editor.data.LiveEditorSource
import org.oncraft.editor.data.SceneDocumentEditorSource
import org.oncraft.editor.ui.EditorApp

fun main() = application {
    val renderPort = System.getProperty("oncraft.render.port")
        ?.toIntOrNull()
        ?: EDITOR_RENDER_PORT
    val liveSource = remember { LiveEditorSource(renderPort) }
    val sceneSource = remember {
        SceneDocumentEditorSource(scenePath = SceneDocumentEditorSource.scenePathFromEnvironment())
    }
    Window(
        onCloseRequest = {
            liveSource.close()
            sceneSource.close()
            exitApplication()
        },
        title = "OnCraft — Engine Editor (read-only scene / live source)",
        state = rememberWindowState(width = 1420.dp, height = 900.dp),
    ) {
        EditorApp(liveSource = liveSource, sceneSource = sceneSource)
    }
}
