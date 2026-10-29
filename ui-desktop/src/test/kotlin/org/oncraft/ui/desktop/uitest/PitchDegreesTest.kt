package org.oncraft.ui.desktop.uitest

import org.oncraft.ui.desktop.render.RenderState
import org.oncraft.ui.desktop.render.MAX_PITCH_SHIFT
import org.oncraft.ui.desktop.render.pitchShiftFor
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Тангаж — «заваливание носа» при резком развороте (псевдо-3D).
 *
 * Отделён от крена намеренно: крен читается как вираж, тангаж — как рывок.
 * Если тангаж начнёт срабатывать на штатном повороте, корабль будет
 * дёргаться вместо того, чтобы лететь ровно.
 */
class PitchDegreesTest {

    @Test
    fun `first frame has no pitch`() {
        // Первого кадра ещё не с чем сравнивать — тангажа нет.
        assertEquals(0f, RenderState().pitchDegrees("a", 90f))
    }

    @Test
    fun `gentle turn does not pitch`() {
        // Штатный вираж ~4°/кадр — ниже порога входа (8°).
        val rs = RenderState()
        rs.pitchDegrees("a", 90f)
        var pitch = 0f
        repeat(20) { i ->
            pitch = rs.pitchDegrees("a", 90f + (i + 1) * 4f)
        }
        assertEquals(0f, pitch, "На штатном вираже нос не должен клевать")
    }

    @Test
    fun `sharp turn produces pitch`() {
        val rs = RenderState()
        rs.pitchDegrees("a", 90f)
        // Резкий разворот: 40° за кадр — сильно выше порога.
        val pitch = rs.pitchDegrees("a", 130f)
        assertTrue(abs(pitch) > 0.1f, "Резкий манёвр должен дать тангаж, получено: $pitch")
    }

    @Test
    fun `left and right sharp turns pitch in opposite directions`() {
        val left = RenderState().apply {
            pitchDegrees("a", 90f)
            repeat(20) { pitchDegrees("a", 130f) }
        }
        val right = RenderState().apply {
            pitchDegrees("b", 90f)
            repeat(20) { pitchDegrees("b", 50f) }
        }
        assertTrue(
            left.pitchDegrees("a", 130f) > 0f && right.pitchDegrees("b", 50f) < 0f,
            "Развороты в разные стороны должны заваливать нос в разные стороны",
        )
    }

    @Test
    fun `pitch returns to level when turning stops`() {
        val rs = RenderState()
        rs.pitchDegrees("a", 90f)
        repeat(20) { rs.pitchDegrees("a", 130f) }
        // Курс замер — тангаж должен уйти почти в ноль.
        // Сглаживание асимптотическое: точный 0 недостижим за конечное
        // число кадров, на экране это уже невидимо.
        repeat(40) { rs.pitchDegrees("a", 130f) }
        val settled = rs.pitchDegrees("a", 130f)
        assertTrue(abs(settled) < 0.01f, "Тангаж не выровнялся: $settled")
    }

    @Test
    fun `pitch is clamped to max`() {
        val rs = RenderState()
        rs.pitchDegrees("a", 0f)
        repeat(30) { rs.pitchDegrees("a", 170f) }
        assertTrue(abs(rs.pitchDegrees("a", 170f)) <= 5f, "Тангаж вышел за максимум")
    }

    @Test
    fun `zero pitch does not shift the sprite`() {
        assertEquals(0f, pitchShiftFor(0f))
    }

    @Test
    fun `pitch shift saturates at max`() {
        assertEquals(MAX_PITCH_SHIFT, pitchShiftFor(5f))
        assertEquals(-MAX_PITCH_SHIFT, pitchShiftFor(-5f))
        // Сверх максимума зажимается, а не растягивается дальше.
        assertEquals(MAX_PITCH_SHIFT, pitchShiftFor(50f))
    }

    @Test
    fun `zero max pitch does not divide by zero`() {
        assertEquals(0f, pitchShiftFor(3f, maxPitchDegrees = 0f))
    }
}
