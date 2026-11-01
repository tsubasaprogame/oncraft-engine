package org.oncraft.ui.desktop.text

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.FragmentKind
import org.oncraft.activity.model.PlaceholderContext
import org.oncraft.activity.model.PlaceholderResolver
import org.oncraft.activity.model.ResolvedFragment

/**
 * ACTIVITY Фаза 6: подсветка подставленных значений в тексте.
 *
 * Проверяем три слоя:
 *  1. Стили назначаются по типу фрагмента (деньги золотым, минус красным).
 *  2. `AnnotatedString` сохраняет разметку по диапазонам.
 *  3. Обычный текст не получает стилей — иначе подсветка «растечётся».
 */
class PlaceholderRendererTest {

    private fun ctx(credits: Long = 350, reputation: Map<String, Int> = emptyMap()) =
        object : PlaceholderContext {
            override fun credits() = credits
            override fun reputation(factionId: String) = reputation[factionId]
            override fun flag(flag: String) = null
            override fun item(itemId: String) = null
            override fun stat(statId: String) = null
            override fun day() = null
            override fun npcName(npcId: String) = null
            override fun factionName(factionId: String) = null
        }

    // ── 1. Стили по типу ─────────────────────────────────────────────────

    @Test
    fun `plain fragment has no style`() {
        // Обычный текст красит внешний Text; дублировать цвет в каждом
        // фрагменте значило бы потерятьTheme-цвет сцены.
        val fragment = ResolvedFragment("Просто текст", FragmentKind.PLAIN)
        assertNull(PlaceholderStyles.styleFor(fragment, Color.White))
    }

    @Test
    fun `credits get a distinct colour and bold`() {
        val style = PlaceholderStyles.styleFor(
            ResolvedFragment("350", FragmentKind.CREDITS),
            Color.White,
        )
        assertNotNull(style)
        assertEquals(Color(0xFFFFC24D), style!!.color)
    }

    @Test
    fun `positive reputation is calm`() {
        val style = PlaceholderStyles.styleFor(
            ResolvedFragment("+5", FragmentKind.REPUTATION),
            Color.White,
        )
        assertEquals(Color(0xFF8CE27A), style!!.color)
    }

    @Test
    fun `negative reputation is alarming`() {
        val style = PlaceholderStyles.styleFor(
            ResolvedFragment("-25", FragmentKind.REPUTATION),
            Color.White,
        )
        assertEquals(Color(0xFFFF6E6E), style!!.color, "Минус должен бросаться в глаза")
    }

    @Test
    fun `unknown placeholder is visually loud`() {
        // Ошибка контента должна быть видна и разработчику, и тестировщику.
        val style = PlaceholderStyles.styleFor(
            ResolvedFragment("{credits_total}", FragmentKind.UNKNOWN),
            Color.White,
        )
        assertEquals(Color(0xFFFF6E6E), style!!.color)
    }

    @Test
    fun `every non-plain kind has a colour`() {
        FragmentKind.entries.filter { it != FragmentKind.PLAIN }.forEach {
            assertNotNull(PlaceholderStyles.colorFor(it), "Нет цвета для $it")
        }
    }

    // ── 2. AnnotatedString ───────────────────────────────────────────────

    @Test
    fun `annotated text matches the resolved plain text`() {
        val resolved = PlaceholderResolver.resolve(
            "На счету {credits} кредитов.",
            ctx(credits = 350),
        )
        val annotated = PlaceholderRenderer.buildAnnotated(resolved)

        assertEquals("На счету 350 кредитов.", annotated.text)
        assertEquals(resolved.plain, annotated.text)
    }

    @Test
    fun `annotated text carries span styles`() {
        val resolved = PlaceholderResolver.resolve("{credits}", ctx(credits = 350))
        val annotated = PlaceholderRenderer.buildAnnotated(resolved)

        val spans = annotated.spanStyles
        assertTrue(spans.isNotEmpty(), "Деньги должны получить SpanStyle")
        assertEquals(0, spans.first().start)
        assertEquals("350".length, spans.first().end)
    }

    @Test
    fun `plain text has no span styles`() {
        val resolved = PlaceholderResolver.resolve("Тело. Кровь.", PlaceholderContext.EMPTY)
        val annotated = PlaceholderRenderer.buildAnnotated(resolved)

        assertEquals("Тело. Кровь.", annotated.text)
        assertTrue(annotated.spanStyles.isEmpty(), "Обычный текст не размечается")
    }

    @Test
    fun `multiple placeholders produce separate spans`() {
        val resolved = PlaceholderResolver.resolve(
            "{credits} и {rep:pirates}",
            ctx(credits = 100, reputation = mapOf("pirates" to -5)),
        )
        val annotated = PlaceholderRenderer.buildAnnotated(resolved)

        assertEquals("100 и -5", annotated.text)
        assertEquals(2, annotated.spanStyles.size, "Два значения — два диапазона")
    }

    @Test
    fun `render helper is equivalent to resolve plus build`() {
        val template = "Кредиты: {credits}"
        val direct = PlaceholderRenderer.render(template, ctx(credits = 42))
        val twoStep = PlaceholderRenderer.buildAnnotated(
            PlaceholderResolver.resolve(template, ctx(credits = 42)),
        )

        assertEquals(direct.text, twoStep.text)
        assertEquals(direct.spanStyles, twoStep.spanStyles)
    }

    // ── 3. Резолв актуален при каждом рендере ────────────────────────────

    @Test
    fun `render reflects the current state every time`() {
        val template = "На счету {credits}"

        val first = PlaceholderRenderer.render(template, ctx(credits = 350))
        val second = PlaceholderRenderer.render(template, ctx(credits = 250))

        assertEquals("На счету 350", first.text)
        assertEquals("На счету 250", second.text, "Текст не должен замирать")
    }
}
