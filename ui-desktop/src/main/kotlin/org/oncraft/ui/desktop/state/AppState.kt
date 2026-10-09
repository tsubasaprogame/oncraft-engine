package org.oncraft.ui.desktop.state

import org.oncraft.app.slices.root.RootSlices

/**
 * TD-73: состояние загрузки приложения. Вынесено из Main.kt.
 */
internal sealed interface AppState {
    data object Loading : AppState
    data class Ready(val root: RootSlices) : AppState
    data class Error(val message: String) : AppState
}
