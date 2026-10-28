package org.oncraft.ui.desktop.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.FragmentKind
import org.oncraft.activity.model.PlaceholderContext

/**
 * ACTIVITY Фаза 6: подсветка доходит до рендера.
 *
 * Аудит 2026-10-27 нашёл дефект: `QuestActivityScreen.kt:269` брал `.plain`,
 * теряя `FragmentKind`, и передавал строку в `TerminalStream(String)`.
 * Значения подставлялись, но **все одного цвета** — фича существовала
 * в модели и тестах, но не в UI.
 *
 * Этот тест — страж: он проверяет не «резолвер умеет», а то, что
 * размеченный текст **не теряет стили** при нарезке под печать.
 */
class PlaceholderHighlightReachTest {

    private fun ctx(credits: Long = 350) = object : PlaceholderContext {
        override fun credits() = credits
        override fun reputation(factionId: String) = null
        override fun flag(flag: String) = null
        override fun item(itemId: String) = null
        override fun stat(statId: String) = null
        override fun day() = null
        override fun npcName(npcId: String) = null
        override fun factionName(factionId: String) = null
    }

    @Test
    fun `render keeps span styles for substituted values`() {
        val text = PlaceholderRenderer.render("На счету {credits} кредитов.", ctx())

        assertEquals("На счету 350 кредитов.", text.text)
        assertTrue(
            text.spanStyles.isNotEmpty(),
            "Значение должно сохранить стиль: иначе подсветка мертва",
        )
    }

    @Test
    fun `span covers exactly the substituted word`() {
        val text = PlaceholderRenderer.render("На счету {credits} кредитов.", ctx())
        val style = text.spanStyles.single()

        assertEquals(
            "350",
            text.text.substring(style.start, style.end),
            "Стиль обязан покрывать ровно подставленное значение",
        )
    }

    @Test
    fun `plain text has no spans`() {
        val text = PlaceholderRenderer.render("Тело. Кровь. И пятно.", ctx())

        assertTrue(
            text.spanStyles.isEmpty(),
            "Авторский текст не должен получать подсветку",
        )
    }

    @Test
    fun `subSequence keeps styles during typewriter printing`() {
        // Печать режет строку по курсору: подсветка не должна слетать
        // на середине — иначе игрок видит цвет только в конце печати.
        val full = PlaceholderRenderer.render("На счету {credits} кредитов.", ctx())
        val partial = full.subSequence(0, 12)

        assertEquals("На счету 350", partial.text)
        assertTrue(
            partial.spanStyles.isNotEmpty(),
            "Нарезка под печать не должна терять стили",
        )
    }

    @Test
    fun `truncated before the value means no span` () {
        val full = PlaceholderRenderer.render("На счету {credits} кредитов.", ctx())
        val partial = full.subSequence(0, 5)

        assertEquals("На сч", partial.text)
        assertTrue(partial.spanStyles.isEmpty(), "До значения стиля ещё нет")
    }

    @Test
    fun `unknown placeholder is highlighted as unknown`() {
        val text = PlaceholderRenderer.render("{credits_total}", ctx())

        assertNotNull(text.spanStyles.firstOrNull(), "Неизвестное должно быть видно")
        assertEquals("{credits_total}", text.text, "Неизвестное не исчезает")
    }

    @Test
    fun `kind survives to the style layer`() {
        // Прямая проверка связи: резолвер даёт CREDITS, стили знают CREDITS.
        val fragments = org.oncraft.activity.model.PlaceholderResolver
            .resolve("{credits}", ctx())
            .fragments
        val credits = fragments.single { it.kind == FragmentKind.CREDITS }

        assertNotNull(
            PlaceholderStyles.styleFor(credits, androidx.compose.ui.graphics.Color.White),
            "У типа CREDITS обязан быть стиль",
        )
    }

    @Test
    fun `scene without placeholders passes through unchanged`() {
        val text = PlaceholderRenderer.render("Обычная сцена без подстановок.", ctx())

        assertEquals("Обычная сцена без подстановок.", text.text)
        assertNull(text.spanStyles.firstOrNull())
    }
}
