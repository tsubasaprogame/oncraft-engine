package org.oncraft.ui.desktop.text

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.FragmentKind
import org.oncraft.activity.model.PlaceholderContext

/**
 * ACTIVITY Фаза 6: плейсхолдеры работают не только в сцене, но и в кнопках.
 *
 * Подпись выбора — такой же авторский текст, и в ней нужны те же значения:
 * «Идти в бар · день {day}», «Отдать {credits} кредитов».
 *
 * Проверяется именно **подпись кнопки**, а не сцена: раньше резолв
 * вызывался только для `sceneText`, и `{credits}` в кнопке показывался
 * бы игроку как фигурные скобки.
 */
class ChoiceLabelPlaceholderTest {

    private fun ctx(credits: Long = 350, day: Int = 3) = object : PlaceholderContext {
        override fun credits() = credits
        override fun reputation(factionId: String) = null
        override fun flag(flag: String) = null
        override fun item(itemId: String) = null
        override fun stat(statId: String) = null
        override fun day() = day
        override fun npcName(npcId: String) = null
        override fun factionName(factionId: String) = null
    }

    @Test
    fun `credits in a button label are substituted`() {
        val text = PlaceholderRenderer.render("Отдать {credits} кредитов", ctx())

        assertEquals("Отдать 350 кредитов", text.text)
    }

    @Test
    fun `day in a button label is substituted`() {
        val text = PlaceholderRenderer.render("Завершить день {day}", ctx(day = 4))

        assertEquals("Завершить день 4", text.text)
    }

    @Test
    fun `label keeps its highlight so the price stands out`() {
        val text = PlaceholderRenderer.render("Отдать {credits} кредитов", ctx())

        assertTrue(text.spanStyles.isNotEmpty(), "Значение в кнопке тоже должно быть подсвечено")
        val span = text.spanStyles.single()
        assertEquals("350", text.text.substring(span.start, span.end))
    }

    @Test
    fun `label without placeholders is untouched`() {
        val text = PlaceholderRenderer.render("Осмотреть тело", ctx())

        assertEquals("Осмотреть тело", text.text)
        assertTrue(text.spanStyles.isEmpty())
    }

    @Test
    fun `several placeholders in one label`() {
        val text = PlaceholderRenderer.render("День {day}: отдать {credits}", ctx(credits = 100, day = 2))

        assertEquals("День 2: отдать 100", text.text)
        assertEquals(2, text.spanStyles.size, "Каждое значение красится отдельно")
    }

    @Test
    fun `unknown placeholder in a label stays visible`() {
        // Игрок увидит скобки — это сигнал автору, а не тихая пустота.
        val text = PlaceholderRenderer.render("Отдать {creds} кредитов", ctx())

        assertEquals("Отдать {creds} кредитов", text.text)
        assertFalse(text.spanStyles.isEmpty(), "Неизвестное тоже подсвечивается — красным")
    }

    @Test
    fun `label stays readable when credits are zero`() {
        val text = PlaceholderRenderer.render("Отдать {credits} кредитов", ctx(credits = 0))

        assertEquals("Отдать 0 кредитов", text.text)
        assertTrue(text.spanStyles.isNotEmpty(), "Ноль — тоже значение, его надо видеть")
    }

    @Test
    fun `highlight colour differs from plain white text`() {
        val text = PlaceholderRenderer.render("{credits}", ctx())
        val span = text.spanStyles.single()

        assertTrue(
            span.item.color != Color.White,
            "Подсветка должна отличаться от обычного текста кнопки",
        )
    }
}
