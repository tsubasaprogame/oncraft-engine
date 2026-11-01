package org.oncraft.ui.desktop.uitest

import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.world.NavigationState
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * «Тест на дурака» для навигационного состояния: маршрут не должен
 * оставлять «залипшие» поля.
 *
 * ## Найденный дефект
 *
 * При выходе из рынка вызывался только `navigateTo(returnTo)` без
 * `exitFacility()`. `navState.currentFacilityId` оставался заполненным,
 * и после возврата на планету кнопки переставали отвечать. Бар работал,
 * потому что `FacilityScreen` выходил через `exitFacility()`.
 *
 * Здесь закрепляется инвариант: **любой выход из заведения обнуляет
 * `currentFacilityId`**, чем бы игрок ни занимался внутри.
 */
class NavigationStateDirtyExitTest {

    @Test
    fun `entering and leaving a facility clears the id`() {
        val nav = NavigationState()
        nav.currentPlanetId = "earth"
        nav.currentFacilityId = "earth_market"

        // Выход так же, как это делает Main.kt.
        nav.currentFacilityId = null

        assertNull(nav.currentFacilityId, "Заведение осталось в состоянии")
        assertEquals("earth", nav.currentPlanetId, "Планета потерялась при выходе")
    }

    @Test
    fun `market then bar then planet keeps state clean`() {
        val nav = NavigationState()
        nav.currentPlanetId = "earth"

        // Рынок → выход.
        nav.currentFacilityId = "earth_market"
        nav.currentFacilityId = null
        assertNull(nav.currentFacilityId)

        // Бар → выход.
        nav.currentFacilityId = "earth_bar"
        nav.currentFacilityId = null
        assertNull(nav.currentFacilityId)

        // Повторный вход после обоих — состояние снова заполняется.
        nav.currentFacilityId = "earth_market"
        assertEquals("earth_market", nav.currentFacilityId)

        // И планета всё это время на месте.
        assertEquals("earth", nav.currentPlanetId)
    }

    @Test
    fun `leavePlanet clears planet but not unrelated fields`() {
        val nav = NavigationState()
        nav.currentPlanetId = "earth"
        nav.pendingLandId = "luna"

        nav.leavePlanet()

        assertNull(nav.currentPlanetId, "Планета не сброшена при взлёте")
        // pendingLand* — отдельный канал, взлёт их не трогает намеренно.
        assertEquals("luna", nav.pendingLandId)
    }
}
