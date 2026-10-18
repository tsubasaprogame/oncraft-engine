package org.oncraft.ui.desktop.state

import org.oncraft.activity.model.ActivityMeta
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.space.model.CelestialBody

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

/**
 * TD-73: данные для экрана задач. Вынесено из Main.kt.
 */
internal data class TasksData(
    val quests: List<String>,
    val story: List<Any>,
    val lore: List<Any>,
    val work: List<Any>,
    val activeActivities: List<ActivityMeta>,
    val availableActivities: List<ActivityMeta> = emptyList(),
    val hasFinale: Boolean = false,
    // TD-138: завершённые Activity — нужны, чтобы AVAILABLE показал «Переиграть».
    val completedIds: Set<String> = emptySet(),
)

/**
 * TD-73: состояние загрузки планеты. Вынесено из Main.kt.
 */
internal sealed interface PlanetUiState {
    data object Loading : PlanetUiState
    data class Ready(val planet: CelestialBody) : PlanetUiState
    data class Error(val message: String) : PlanetUiState
}

/**
 * TD-73: состояние загрузки галактики. Вынесено из Main.kt.
 */
internal sealed interface GalaxyLoadState {
    data object Loading : GalaxyLoadState
    data class Ready(val galaxy: Galaxy) : GalaxyLoadState
    data class Error(val message: String) : GalaxyLoadState
}

