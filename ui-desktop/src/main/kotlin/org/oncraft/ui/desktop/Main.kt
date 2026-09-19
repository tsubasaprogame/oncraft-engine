package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    data class Planet(val planetId: String) : Screen
    data class Facility(val facilityId: String) : Screen
}

private sealed interface PlanetUiState {
    data object Loading : PlanetUiState
    data class Ready(val planet: org.oncraft.galaxy.model.Planet) : PlanetUiState
    data class Error(val message: String) : PlanetUiState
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
    var currentPlanetId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val r = ctx.galaxyEngine.current()
        if (r is Result.Success) {
            currentPlanetId = r.value.currentPlanetId
        }
    }

    val scope = rememberCoroutineScope()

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
                    // Запустить galaxyEngine ОДИН раз при загрузке галактики
                    LaunchedEffect(gs) {
                        val current = ctx.galaxyEngine.current()
                        if (current is Result.Failure) {
                            val started = ctx.galaxyEngine.start(gs.galaxy)
                            if (started is Result.Failure) {
                                System.err.println("[Galaxy] start failed: ${started.error.message}")
                            }
                        }
                    }

                    when (val s = screen) {
                        is Screen.Galaxy -> GalaxyMapView(
                            galaxy = gs.galaxy,
                            currentSystemId = gs.galaxy.startSystemId,
                            onSystemClick = { screen = Screen.System(it) }
                        )
                        is Screen.System -> {
                            val session = remember(s.systemId) {
                                ctx.sessionLoader(s.systemId)
                            }

                            // Синхронизировать galaxyEngine с этой системой
                            LaunchedEffect(s.systemId) {
                                val readyGalaxy = galaxyState as? GalaxyLoadState.Ready
                                if (readyGalaxy != null) {
                                    val current = (ctx.galaxyEngine.current() as? Result.Success)?.value
                                    val newState = org.oncraft.galaxy.model.GalaxyState.Active(
                                        galaxyId = readyGalaxy.galaxy.id,
                                        currentSystemId = s.systemId,
                                        currentPlanetId = null,
                                        currentFacilityId = null,
                                        fuel = current?.fuel ?: readyGalaxy.galaxy.startFuel,
                                        visitedSystemIds = (current?.visitedSystemIds ?: emptySet()) + s.systemId
                                    )
                                    val restored = ctx.galaxyEngine.restore(readyGalaxy.galaxy, newState)
                                    if (restored is Result.Failure) {
                                        System.err.println("[Galaxy] restore failed: ${restored.error.message}")
                                    } else {
                                        currentPlanetId = null
                                    }
                                }
                            }

                            if (session != null) {
                                SystemMapView(
                                    session = session,
                                    onBack = { screen = Screen.Galaxy },
                                    onPlanetClick = { planetId ->
                                        scope.launch {
                                            kotlinx.coroutines.delay(50)
                                            when (val r = ctx.galaxyEngine.land(planetId)) {
                                                is Result.Success -> {
                                                    currentPlanetId = planetId
                                                    screen = Screen.Planet(planetId)
                                                }
                                                is Result.Failure -> {
                                                    System.err.println("[Land] failed: ${r.error.message}")
                                                }
                                            }
                                        }
                                    }
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text("Failed to load system: ${s.systemId}", color = Color.Red)
                                }
                            }
                        }
                        is Screen.Planet -> {
                            val planetState by produceState<PlanetUiState>(initialValue = PlanetUiState.Loading) {
                                value = when (val r = ctx.galaxyEngine.currentPlanet()) {
                                    is Result.Success -> when (val p = r.value) {
                                        null -> PlanetUiState.Error("Not on any planet")
                                        else -> PlanetUiState.Ready(p)
                                    }
                                    is Result.Failure -> PlanetUiState.Error(r.error.message ?: "load failed")
                                }
                            }
                            when (val ps = planetState) {
                                is PlanetUiState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                                is PlanetUiState.Error -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                    Text(ps.message, color = Color.Red)
                                }
                                is PlanetUiState.Ready -> {
                                    PlanetScreen(
                                        planet = ps.planet,
                                        onTakeOff = {
                                            scope.launch {
                                                when (val r = ctx.galaxyEngine.takeOff()) {
                                                    is Result.Success -> {
                                                    currentPlanetId = null
                                                    val sysId = r.value.currentSystemId
                                                    if (sysId.isNotBlank()) {
                                                        screen = Screen.System(sysId)
                                                    } else {
                                                        System.err.println("[TakeOff] currentSystemId is blank, fallback to Galaxy")
                                                        screen = Screen.Galaxy
                                                    }
                                                    }
                                                    is Result.Failure -> {
                                                        System.err.println("[TakeOff] failed: ${r.error.message}")
                                                    }
                                                }
                                            }
                                        },
                                        onFacilityClick = { facilityId ->
                                            screen = Screen.Facility(facilityId)
                                        }
                                    )
                                }
                            }
                        }
                        is Screen.Facility -> {
                            val planetResult by produceState<org.oncraft.galaxy.model.Planet?>(initialValue = null) {
                                value = when (val r = ctx.galaxyEngine.currentPlanet()) {
                                    is Result.Success -> r.value
                                    is Result.Failure -> null
                                }
                            }
                            when (val pr = planetResult) {
                                null -> {
                                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                }
                                else -> {
                                    val facility = pr.facilities.find { it.id == s.facilityId }
                                    if (facility != null) {
                                        FacilityScreen(
                                            facility = facility,
                                            planet = pr,
                                            onBack = { screen = Screen.Planet(pr.id) }
                                        )
                                    } else {
                                        System.err.println("[Facility] not found: ${s.facilityId}")
                                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                                            Text("Facility not found: ${s.facilityId}", color = Color.Red)
                                        }
                                    }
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
