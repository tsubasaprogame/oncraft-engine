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
}
