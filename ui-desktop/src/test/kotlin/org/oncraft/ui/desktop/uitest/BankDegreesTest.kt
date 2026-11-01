package org.oncraft.ui.desktop.uitest

import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.render.RenderState
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Крен корпуса по скорости изменения курса (псевдо-3D вираж).
 *
 * Проверяется чистыми числами: рисование спрайта тестами не поймать,
 * а вот «крен не появляется» или «крен скачет на 360» — ловится здесь.
 */
class BankDegreesTest {

    @Test
    fun `first frame has no bank`() {
        // Предыдущего курса нет — наклонять не от чего.
        assertEquals(0f, RenderState().bankDegrees("a", 90f))
    }

    @Test
    fun `turning left and right gives opposite bank`() {
        val left = RenderState().apply {
            bankDegrees("a", 90f)          // база
            bankDegrees("a", 96f)          // поворот в одну сторону
        }
        val right = RenderState().apply {
            bankDegrees("b", 90f)
            bankDegrees("b", 84f)          // в другую
        }
        val l = left.bankDegrees("a", 102f)
        val r = right.bankDegrees("b", 78f)
        assertTrue(l > 0f && r < 0f, "Зеркальные повороты должны давать разный знак: $l / $r")
    }

    @Test
    fun `bank is clamped to max`() {
        val rs = RenderState()
        rs.bankDegrees("a", 0f)
        // Резкий разворот на 120° за кадр — крен не должен перевернуть спрайт.
        val bank = rs.bankDegrees("a", 120f)
        assertTrue(abs(bank) <= 16f, "Крен вышел за предел: $bank")
    }

    @Test
    fun `wrap around 360 does not spike the bank`() {
        val rs = RenderState()
        // Переход через 0/360: курс накапливается, разница должна нормализоваться.
        rs.bankDegrees("a", 358f)
        val bank = rs.bankDegrees("a", 362f)
        // Без нормализации delta была бы 4° (норма) — проверяем, что не 356°.
        assertTrue(abs(bank) <= 16f, "Крен скачнул на переходе через круг: $bank")
    }

    @Test
    fun `straight flight keeps zero bank`() {
        val rs = RenderState()
        rs.bankDegrees("a", 45f)
        val bank = rs.bankDegrees("a", 45f)
        assertEquals(0f, bank)
    }

    @Test
    fun `ships keep independent bank state`() {
        val rs = RenderState()
        rs.bankDegrees("a", 0f)
        rs.bankDegrees("b", 100f)
        rs.bankDegrees("a", 20f)
        // Второй корабль стоит на месте — у него крена нет.
        assertEquals(0f, rs.bankDegrees("b", 100f))
    }

    @Test
    fun `bank ramps up instead of jumping`() {
        val rs = RenderState()
        rs.bankDegrees("a", 0f)
        // Один резкий кадр не должен сразу дать полный крен.
        val first = rs.bankDegrees("a", 40f)
        assertTrue(abs(first) < 16f, "Крен прыгнул сразу на максимум: $first")
    }

    @Test
    fun `sub-degree jitter does not grow the bank`() {
        val rs = RenderState()
        rs.bankDegrees("a", 0f)
        rs.bankDegrees("a", 30f)
        val settled = rs.bankDegrees("a", 30f)
        // Округление курса даёт доли градуса — это шум, а не поворот.
        // Крен от него не растёт: цель — ноль, сглаживание только тянет вниз.
        val jittered = rs.bankDegrees("a", 30.4f)
        assertTrue(abs(jittered) <= abs(settled), "Шум усилил крен: $settled -> $jittered")
    }

    @Test
    fun `bank decays back to zero after the turn ends`() {
        val rs = RenderState()
        rs.bankDegrees("a", 0f)
        // Несколько кадров реального поворота.
        var h = 0f
        repeat(20) {
            h += 4f
            rs.bankDegrees("a", h)
        }
        val duringTurn = rs.bankDegrees("a", h)
        // Порог низкий намеренно: набор крена медленный (~7 с до полного),
        // поэтому за 20 кадров набирается меньше градуса. Здесь важно,
        // что крен вообще есть и потом затухает, а не его величина.
        assertTrue(duringTurn > 0.1f, "Крен не появился: $duringTurn")

        // Курс замер — крен должен успокоиться (сглаживание тянет к нулю).
        var after = duringTurn
        repeat(80) {
            h += 0.5f
            after = rs.bankDegrees("a", h)
        }
        assertTrue(abs(after) < abs(duringTurn) / 2f, "Крен не затухает: $after")
    }

    @Test
    fun `bank builds up over seconds, not frames`() {
        // Первые 20 кадров (~0.33 с) — корабль должен только начать крениться.
        // Резкий набор виден именно здесь: если за треть секунды крен
        // уже большой — вираж читается как рывок.
        val rs = RenderState()
        var h = 0f
        rs.bankDegrees("a", h)
        var afterThirdOfSecond = 0f
        repeat(20) {
            h += 4f
            afterThirdOfSecond = rs.bankDegrees("a", h)
        }
        assertTrue(
            abs(afterThirdOfSecond) < 3f,
            "За треть секунды крен ${afterThirdOfSecond}° — слишком резко",
        )
    }

    @Test
    fun `default maximum bank stays gentle`() {
        // Полный крен 10° — это предел комфорта: 16° на спрайте читается
        // как переворот, а не как вираж.
        val rs = RenderState()
        var h = 0f
        rs.bankDegrees("a", h)
        var peak = 0f
        repeat(400) {
            h += 12f
            peak = maxOf(peak, abs(rs.bankDegrees("a", h)))
        }
        assertTrue(peak <= 10.1f, "Крен вышел за 10°: $peak")
    }
}
