package org.oncraft.ui.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.oncraft.app.source.FileGalaxySource
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Paths

private sealed interface Screen {
    data object Galaxy : Screen
    data class System(val systemId: String) : Screen
}

private sealed interface GalaxyUiState {
    data object Loading : GalaxyUiState
    data class Ready(val galaxy: org.oncraft.galaxy.model.Galaxy) : GalaxyUiState
    data class Error(val message: String) : GalaxyUiState
}

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "OnCraft") {
        MaterialTheme {
            val galaxySource = remember {
                val candidates = listOf(
                    Paths.get("../app/src/main/resources/galaxy"),
                    Paths.get("app/src/main/resources/galaxy")
                )
                val dir = candidates.firstOrNull { Files.exists(it) }
                    ?: Paths.get("../app/src/main/resources/galaxy")
                FileGalaxySource(dir)
            }
            val galaxyState by produceState<GalaxyUiState>(initialValue = GalaxyUiState.Loading) {
                value = when (val r = galaxySource.load()) {
                    is Result.Success -> GalaxyUiState.Ready(r.value)
                    is Result.Failure -> GalaxyUiState.Error(r.error.message ?: "load failed")
                }
            }

            var screen by remember { mutableStateOf<Screen>(Screen.Galaxy) }

            when (val gs = galaxyState) {
                is GalaxyUiState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is GalaxyUiState.Error -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(gs.message, color = Color.Red)
                }
                is GalaxyUiState.Ready -> {
                    when (val s = screen) {
                        is Screen.Galaxy -> GalaxyMapView(
                            galaxy = gs.galaxy,
                            currentSystemId = gs.galaxy.startSystemId,
                            onSystemClick = { screen = Screen.System(it) }
                        )
                        is Screen.System -> {
                            val systemMap = remember(s.systemId) {
                                SystemMapLoader.load(s.systemId)
                            }
                            if (systemMap != null) {
                                SystemMapView(
                                    systemMap = systemMap,
                                    onBack = { screen = Screen.Galaxy }
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Failed to load system: ${s.systemId}", color = Color.Red)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
