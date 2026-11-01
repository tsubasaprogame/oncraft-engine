package org.oncraft.ui.desktop.nav

/**
 * TD-73: экраны UI. Вынесено из Main.kt.
 *
 * Каждый экран, которому нужно вернуться, несёт [returnTo] —
 * единый путь навигации через `navigateTo`.
 */
internal sealed interface Screen {
    data object MainMenu : Screen
    data object Galaxy : Screen
    data class System(val systemId: String) : Screen
    data class Planet(val planetId: String) : Screen
    data class Facility(val facilityId: String) : Screen
    data class Dialogue(val dialogueId: String, val npcId: String) : Screen
    data class TasksList(val facilityId: String?) : Screen
    data class ActivityDetail(
        val facilityId: String?,
        val activityId: String,
        val returnTo: Screen = Galaxy,
    ) : Screen
    data class Ship(val returnTo: Screen = Galaxy) : Screen
    data class Market(val facilityId: String, val returnTo: Screen = Galaxy) : Screen
    /** Склад локации: обмен между трюмом корабля и бесконечным инвентарём локации. */
    data class Storage(
        val locationId: String,
        val locationName: String,
        val returnTo: Screen = Galaxy,
    ) : Screen
}
