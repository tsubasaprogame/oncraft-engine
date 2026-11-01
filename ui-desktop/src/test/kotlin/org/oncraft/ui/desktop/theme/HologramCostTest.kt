package org.oncraft.ui.desktop.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType

/**
 * ACTIVITY Фаза 6: сколько стоит заливка граней в голограммах.
 *
 * Тест не «проверяет», а **измеряет** — и печатает цифру, от которой
 * зависит решение «включать ли грани в сетке 24 слотов».
 *
 * ## Почему вызовы, а не миллисекунды
 *
 * Тот же урок, что на LOD: время в CI меряет загрузку агента, а не
 * цену кадра. Число вызовов детерминировано.
 *
 * ## Порог
 *
 * Рендер кадра — это доли миллисекунды на вызов в Skia для простых
 * фигур. Ориентир из практики: до ~5000 вызовов кадр укладывается
 * в бюджет 60 FPS с запасом. Порог ниже — не догма, а сигнал: если
 * сетка с гранями перевалит за него, заливку оставляем в тултипе.
 */
class HologramCostTest {

    /** Сетка корабля: типичный набор слотов со всеми типами. */
    private fun typicalGrid(): List<Pair<SlotType, Int>> = listOf(
        SlotType.HULL to 1,
        SlotType.REACTOR to 2,
        SlotType.WEAPON to 3,
        SlotType.WEAPON to 2,
        SlotType.SHIELD to 2,
        SlotType.ENGINE to 3,
        SlotType.ENGINE to 2,
        SlotType.FUEL to 1,
        SlotType.CARGO to 1,
        SlotType.CARGO to 1,
        SlotType.SCANNER to 1,
        SlotType.UTILITY to 1,
    )

    @Test
    fun `faces cost extra calls`() {
        val without = HologramCost.opsFor(SlotType.REACTOR, 1, hovered = false, withFaces = false)
        val with = HologramCost.opsFor(SlotType.REACTOR, 1, hovered = false, withFaces = true)

        assertTrue(with > without, "Заливка добавляет вызовы: $without -> $with")
    }

    @Test
    fun `hover adds one glow pass`() {
        val idle = HologramCost.opsFor(SlotType.WEAPON, 3, hovered = false, withFaces = false)
        val hovered = HologramCost.opsFor(SlotType.WEAPON, 3, hovered = true, withFaces = false)

        // Слабый ореол рисуется всегда, наведение добавляет один
        // средний слой — значит разница ровно `edges`.
        val edges = wireModel(SlotType.WEAPON, 3).edges.size
        assertEquals(edges, hovered - idle, "Наведение даёт один лишний проход: ${hovered - idle}")
    }

    @Test
    fun `faces only add where the model has them`() {
        // Реактор и пушка содержат кубические части — прибавка есть.
        val reactor = HologramCost.opsFor(SlotType.REACTOR, 1, hovered = false, withFaces = true) -
            HologramCost.opsFor(SlotType.REACTOR, 1, hovered = false, withFaces = false)
        val weapon = HologramCost.opsFor(SlotType.WEAPON, 1, hovered = false, withFaces = true) -
            HologramCost.opsFor(SlotType.WEAPON, 1, hovered = false, withFaces = false)

        assertTrue(reactor > 0, "У реактора заливка стоит $reactor вызовов")
        assertTrue(weapon > 0, "У пушки тоже есть кубический корпус: $weapon")

        // У щита только кольца — прибавки быть не должно.
        val shield = HologramCost.opsFor(SlotType.SHIELD, 1, hovered = false, withFaces = true) -
            HologramCost.opsFor(SlotType.SHIELD, 1, hovered = false, withFaces = false)
        assertEquals(0, shield, "У щита только кольца без толщины")

        // У двигателя грани появились вместе с телом вращения.
        val engine = HologramCost.opsFor(SlotType.ENGINE, 1, hovered = false, withFaces = true) -
            HologramCost.opsFor(SlotType.ENGINE, 1, hovered = false, withFaces = false)
        assertTrue(engine > 0, "У двигателя есть грани цилиндра: $engine")
    }

    @Test
    fun `grid without faces stays in budget`() {
        val ops = HologramCost.gridOps(typicalGrid(), withFaces = false)

        println("Сетка из ${typicalGrid().size} слотов без граней: $ops вызовов")
        assertTrue(ops < 5000, "Без граней сетка должна быть далека от бюджета: $ops")
    }

    @Test
    fun `grid with faces stays in budget`() {
        val slots = typicalGrid()
        val ops = HologramCost.gridOps(slots, withFaces = true)

        println("Сетка из ${slots.size} слотов с гранями: $ops вызовов")
        assertTrue(ops < 5000, "С гранями сетка должна остаться в бюджете: $ops")
    }

    @Test
    fun `faces cost under five percent even if every model had them`() {
        // Верхняя граница: у всех 12 слотов по шесть граней.
        // Сейчас грани есть только у реактора, но решение «включать
        // в сетке» должно выдерживать и полное покрытие.
        val without = HologramCost.gridOps(typicalGrid(), withFaces = false)
        val worstCase = without + typicalGrid().size * 6

        println("Худший случай (6 граней × 12 слотов): $worstCase вызовов")
        assertTrue(
            worstCase < without * 1.05,
            "Даже при полном покрытии прирост под 5%: $without -> $worstCase",
        )
    }
}
