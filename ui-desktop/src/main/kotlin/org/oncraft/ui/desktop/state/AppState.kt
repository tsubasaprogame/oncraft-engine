package org.oncraft.ui.desktop.state

import org.oncraft.app.slices.root.RootSlices

/**
 * TD-73: состояние загрузки приложения. Вынесено из Main.kt.
 * TD-83: добавлены save/load callbacks.
 */
internal sealed interface AppState {
    data object Loading : AppState
    data class Ready(
        val root: RootSlices,
        val onSave: (String) -> Unit = {},
        val onLoad: (String) -> Unit = {},
        val hasSave: Boolean = false
    ) : AppState
    data class Error(val message: String) : AppState
}
