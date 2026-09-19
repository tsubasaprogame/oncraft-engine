package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.oncraft.app.AppContext
import org.oncraft.app.createAppContext
import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerState

private sealed interface AppState {
    data object Loading : AppState
    data class Ready(val ctx: AppContext, val player: PlayerState.Active) : AppState
    data class Error(val message: String) : AppState
}

private sealed interface Screen {
    data object Galaxy : Screen
    data class System(val systemId: String) : Screen
}

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "OnCraft") {
        MaterialTheme {
            val appState by produceState<AppState>(initialValue = AppState.Loading) {
                value = try {
                    val ctx = createAppContext(emptyArray())
                    val playerState = (ctx.playerEngine.current() as? Result.Success)?.value
                    if (playerState is PlayerState.Active) {
                        AppState.Ready(ctx, playerState)
                    } else {
                        AppState.Error("PlayerState is not Active")
                    }
                } catch (e: Exception) {
                    AppState.Error("Init failed: ${e.message}")
                }
            }

            when (val st = appState) {
                is AppState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is AppState.Error -> Box(
                    Modifier.fillMaxSize().background(Color(0xFF0B1020)),
                    Alignment.Center
                ) {
                    Text(st.message, color = Color.Red)
                }
                is AppState.Ready -> OnCraftApp(st.ctx, st.player)
            }
        }
    }
}

@Composable
private fun OnCraftApp(ctx: AppContext, player: PlayerState.Active) {
    var screen by remember { mutableStateOf<Screen>(Screen.Galaxy) }

    val galaxyState by produceState<GalaxyLoadState>(initialValue = GalaxyLoadState.Loading) {
        value = when (val r = ctx.galaxySource.load()) {
            is Result.Success -> GalaxyLoadState.Ready(r.value)
            is Result.Failure -> GalaxyLoadState.Error(r.error.message ?: "galaxy load failed")
        }
    }

    Column(Modifier.fillMaxSize()) {
        PlayerHud(player, ctx.playerShipRef)
        Box(Modifier.fillMaxSize()) {
            when (val gs = galaxyState) {
                is GalaxyLoadState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is GalaxyLoadState.Error -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(gs.message, color = Color.Red)
                }
                is GalaxyLoadState.Ready -> {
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
                                    Text("Failed to load: ${s.systemId}", color = Color.Red)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface GalaxyLoadState {
    data object Loading : GalaxyLoadState
    data class Ready(val galaxy: org.oncraft.galaxy.model.Galaxy) : GalaxyLoadState
    data class Error(val message: String) : GalaxyLoadState
}
