package org.oncraft.ui.desktop.world

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * TD-74 Шов 3, группа 2: состояние локации — посадка, взлёт, facility.
 *
 * Вынесено из OnCraftApp (Main.kt). Отвечает на вопросы:
 *   «где игрок сейчас» (планета, родитель, facility)
 *   «куда он садится» (pending landing + прогресс анимации)
 *   «как идёт взлёт» (прогресс)
 *
 * Отделено от [SystemViewState] (бой/мир), потому что жизненный цикл другой:
 * посадка живёт дольше боя и переживает его завершение.
 */
internal class NavigationState {

    // --- Текущая локация ---

    /** Планета, на которой находится игрок. null — в космосе. */
    var currentPlanetId: String? by mutableStateOf(null)

    /** Родительская планета, если игрок на луне. */
    var currentParentPlanetId: String? by mutableStateOf(null)

    /** Facility, в которой находится игрок. null — не внутри facility. */
    var currentFacilityId: String? by mutableStateOf(null)

    // --- Посадка ---

    /** id цели, к которой запланирована посадка. null — посадки нет. */
    var pendingLandId: String? by mutableStateOf(null)

    /** Родительская планета для pendingLandId (посадка на луну). */
    var pendingLandParentId: String? by mutableStateOf(null)

    /** Прогресс анимации посадки 0..1. */
    var landingProgress: Float by mutableStateOf(0f)

    /** true — анимация посадки запущена. */
    var landingActive: Boolean by mutableStateOf(false)

    // --- Взлёт ---

    /** Прогресс анимации взлёта 0..1. */
    var takeoffProgress: Float by mutableStateOf(0f)

    /** true — анимация взлёта запущена. */
    var takeoffActive: Boolean by mutableStateOf(false)

    /**
     * Запланировать посадку на объект.
     * @param parentId родительская планета для луны, иначе null
     */
    fun planLanding(targetId: String, parentId: String?) {
        pendingLandId = targetId
        pendingLandParentId = parentId
    }

    /** Отменить запланированную посадку (не трогая текущую локацию). */
    fun cancelLanding() {
        pendingLandId = null
        pendingLandParentId = null
        landingActive = false
        landingProgress = 0f
    }

    /** Игрок прибыл на планету/луну — зафиксировать локацию. */
    fun arriveAt(planetId: String, parentPlanetId: String?) {
        currentPlanetId = planetId
        currentParentPlanetId = parentPlanetId
        pendingLandId = null
        pendingLandParentId = null
    }

    /** Игрок покинул планету. */
    fun leavePlanet() {
        currentPlanetId = null
        currentParentPlanetId = null
        currentFacilityId = null
    }
}
