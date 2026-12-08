package org.oncraft.editor

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.oncraft.editor.ui.EditorApp

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "OnCraft — Engine Editor (prototype shell)",
        state = rememberWindowState(width = 1420.dp, height = 900.dp),
    ) {
        EditorApp()
    }
}
