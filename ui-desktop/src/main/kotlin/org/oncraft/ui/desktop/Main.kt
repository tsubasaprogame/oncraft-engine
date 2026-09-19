package org.oncraft.ui.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.oncraft.app.source.FileGalaxySource
import org.oncraft.core.errors.Result
import org.oncraft.galaxy.model.Galaxy
import java.nio.file.Paths

private sealed interface GalaxyUiState {
    object Loading : GalaxyUiState
    data class Ready(val galaxy: Galaxy) : GalaxyUiState
    data class Error(val message: String) : GalaxyUiState
}

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "OnCraft — Galaxy Map"
    ) {
        MaterialTheme {
            val source = remember {
                // Gradle :ui-desktop:run ставит CWD в ui-desktop/, не в корень.
                // Пробуем несколько путей относительно CWD.
                val candidates = listOf(
                    java.nio.file.Paths.get("../app/src/main/resources/galaxy"),
                    java.nio.file.Paths.get("app/src/main/resources/galaxy"),
                    java.nio.file.Paths.get("../../app/src/main/resources/galaxy")
                )
                val galaxyDir = candidates.firstOrNull { java.nio.file.Files.exists(it) }
                    ?: java.nio.file.Paths.get("../app/src/main/resources/galaxy")
                FileGalaxySource(galaxyDir)
            }
            val state by produceState<GalaxyUiState>(initialValue = GalaxyUiState.Loading) {
                value = when (val result = source.load()) {
                    is Result.Success -> GalaxyUiState.Ready(result.value)
                    is Result.Failure -> GalaxyUiState.Error(
                        result.error.message ?: "Failed to load galaxy"
                    )
                }
            }
            when (val s = state) {
                is GalaxyUiState.Loading -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
                is GalaxyUiState.Ready -> GalaxyMapView(
                    galaxy = s.galaxy,
                    currentSystemId = s.galaxy.startSystemId
                )
                is GalaxyUiState.Error -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(s.message, color = Color.Red)
                }
            }
        }
    }
}
