package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 6: подстановка значений состояния в текст.
 *
 * Проверяем три вещи, и вторая важнее первой:
 *  1. Значения подставляются и получают правильный тип (для подсветки).
 *  2. Неизвестный плейсхолдер **не исчезает** и попадает в `unknown` —
 *     молчаливая пустая строка скрыла бы ошибку контента.
 *  3. Обычный текст без плейсхолдеров проходит без изменений
 *     (совместимость со всем существующим контентом).
 */
class PlaceholderResolverTest {

    private fun ctx(
        credits: Long? = null,
        reputation: Map<String, Int> = emptyMap(),
        flags: Set<String> = emptySet(),
        items: Map<String, Int> = emptyMap(),
        stats: Map<String, Int> = emptyMap(),
        day: Int? = null,
        npcs: Map<String, String> = emptyMap(),
        factions: Map<String, String> = emptyMap(),
    ) = object : PlaceholderContext {
        override fun credits() = credits
        override fun reputation(factionId: String) = reputation[factionId]
        override fun flag(flag: String) = if (flag in flags) true else if (flags.isEmpty()) null else false
        override fun item(itemId: String) = items[itemId]
        override fun stat(statId: String) = stats[statId]
        override fun day() = day
        override fun npcName(npcId: String) = npcs[npcId]
        override fun factionName(factionId: String) = factions[factionId]
    }

    // ── 1. Подстановка значений ──────────────────────────────────────────

    @Test
    fun `credits are substituted and typed`() {
        val r = PlaceholderResolver.resolve("На счету {credits} кредитов.", ctx(credits = 350))

        assertEquals("На счету 350 кредитов.", r.plain)
        assertFalse(r.hasUnknown)
        val fragment = r.fragments.single { it.kind == FragmentKind.CREDITS }
        assertEquals("350", fragment.text)
    }

    @Test
    fun `reputation carries the sign`() {
        val negative = PlaceholderResolver.resolve("{rep:pirates}", ctx(reputation = mapOf("pirates" to -25)))
        assertEquals("-25", negative.plain)

        val positive = PlaceholderResolver.resolve("{rep:pirates}", ctx(reputation = mapOf("pirates" to 5)))
        assertEquals("+5", positive.plain, "Положительная репутация должна читаться со знаком")
    }

    @Test
    fun `flag renders as yes or no`() {
        val set = PlaceholderResolver.resolve(
            "{flag:tutorial_done}",
            ctx(flags = setOf("tutorial_done")),
        )
        assertEquals("да", set.plain)

        // Контекст с непустым набором флагов: отсутствие означает «нет».
        val unsetCtx = object : PlaceholderContext {
            override fun credits(): Long? = null
            override fun reputation(factionId: String): Int? = null
            override fun flag(flag: String): Boolean? = false
            override fun item(itemId: String): Int? = null
            override fun stat(statId: String): Int? = null
            override fun day(): Int? = null
            override fun npcName(npcId: String): String? = null
            override fun factionName(factionId: String): String? = null
        }
        assertEquals("нет", PlaceholderResolver.resolve("{flag:x}", unsetCtx).plain)
    }

    @Test
    fun `item renders presence`() {
        val has = PlaceholderResolver.resolve("{item:red_card}", ctx(items = mapOf("red_card" to 2)))
        assertEquals("есть", has.plain)

        val hasNot = PlaceholderResolver.resolve("{item:red_card}", ctx(items = mapOf("red_card" to 0)))
        assertEquals("нет", hasNot.plain)
    }

    @Test
    fun `stat and day are substituted`() {
        val r = PlaceholderResolver.resolve(
            "День {day}, выгорание {stat:burnout}",
            ctx(day = 3, stats = mapOf("burnout" to 42)),
        )
        assertEquals("День 3, выгорание 42", r.plain)
    }

    @Test
    fun `names are substituted`() {
        val r = PlaceholderResolver.resolve(
            "{name:npc:sidorov} из {name:faction:pirates}",
            ctx(
                npcs = mapOf("sidorov" to "Капитан Сидоров"),
                factions = mapOf("pirates" to "Пираты"),
            ),
        )
        assertEquals("Капитан Сидоров из Пираты", r.plain)
        assertTrue(r.fragments.any { it.kind == FragmentKind.NAME })
    }

    @Test
    fun `several placeholders in one line`() {
        val r = PlaceholderResolver.resolve(
            "{credits}|{day}|{rep:pirates}",
            ctx(credits = 100, day = 2, reputation = mapOf("pirates" to -10)),
        )
        assertEquals("100|2|-10", r.plain)
        assertFalse(r.hasUnknown)
    }

    // ── 2. Неизвестное не исчезает ───────────────────────────────────────

    @Test
    fun `unknown placeholder stays visible`() {
        val r = PlaceholderResolver.resolve("На счету {credits_total} кредитов", ctx(credits = 350))

        assertEquals("На счету {credits_total} кредитов", r.plain, "Опечатка должна быть видна")
        assertEquals(listOf("{credits_total}"), r.unknown)
        assertTrue(r.fragments.any { it.kind == FragmentKind.UNKNOWN })
    }

    @Test
    fun `known type with missing data is unknown not zero`() {
        // «репутации нет» и «репутация 0» — разные вещи.
        val r = PlaceholderResolver.resolve("{rep:pirates}", ctx(reputation = emptyMap()))

        assertEquals("{rep:pirates}", r.plain)
        assertTrue(r.hasUnknown)
    }

    @Test
    fun `malformed placeholder is unknown`() {
        val r = PlaceholderResolver.resolve("{name:npc}", ctx())
        assertTrue(r.hasUnknown, "name без подтипа — ошибка контента")
    }

    @Test
    fun `empty context makes everything unknown`() {
        val r = PlaceholderResolver.resolve("{credits} и {day}", PlaceholderContext.EMPTY)
        assertEquals("{credits} и {day}", r.plain)
        assertEquals(2, r.unknown.size)
    }

    // ── 3. Совместимость и граничные случаи ──────────────────────────────

    @Test
    fun `plain text passes through unchanged`() {
        val text = "Тело. Кровь. И пятно, которое не кровь."
        val r = PlaceholderResolver.resolve(text, ctx(credits = 100))

        assertEquals(text, r.plain)
        assertFalse(r.hasUnknown)
        assertEquals(1, r.fragments.size, "Единый авторский фрагмент")
        assertEquals(FragmentKind.PLAIN, r.fragments.single().kind)
    }

    @Test
    fun `text without placeholders does not depend on context`() {
        val text = "Просто текст"
        assertEquals(
            PlaceholderResolver.resolve(text, PlaceholderContext.EMPTY).plain,
            PlaceholderResolver.resolve(text, ctx(credits = 999)).plain,
        )
    }

    @Test
    fun `unclosed brace does not throw`() {
        val r = PlaceholderResolver.resolve("Начало {credits", ctx(credits = 5))
        assertEquals("Начало {credits", r.plain)
    }

    @Test
    fun `double brace is an escape`() {
        val r = PlaceholderResolver.resolve("{{credits}} не подставляется", ctx(credits = 5))
        assertEquals("{credits} не подставляется", r.plain)
        assertFalse(r.hasUnknown)
    }

    @Test
    fun `empty template is empty`() {
        val r = PlaceholderResolver.resolve("", ctx(credits = 1))
        assertEquals("", r.plain)
        assertTrue(r.fragments.isEmpty())
    }

    // ── 4. extract для валидатора ────────────────────────────────────────

    @Test
    fun `extract lists placeholders without resolving`() {
        val list = PlaceholderResolver.extract("А {credits} Б {stat:burnout} В")
        assertEquals(listOf("credits", "stat:burnout"), list)
    }

    @Test
    fun `extract ignores escapes`() {
        assertEquals(emptyList<String>(), PlaceholderResolver.extract("{{credits}}"))
    }

    @Test
    fun `extract finds placeholder in real scene`() {
        val scene = "На счету {credits} кредитов. Репутация: {rep:pirates}. День {day}."
        assertEquals(listOf("credits", "rep:pirates", "day"), PlaceholderResolver.extract(scene))
    }

    // ── 5. Резолв актуален, а не заморожен ───────────────────────────────

    @Test
    fun `same template gives different text for different state`() {
        // Главное свойство: резолв при рендере, а не при генерации.
        val template = "На счету {credits}"

        val before = PlaceholderResolver.resolve(template, ctx(credits = 350))
        val after = PlaceholderResolver.resolve(template, ctx(credits = 250))

        assertEquals("На счету 350", before.plain)
        assertEquals("На счету 250", after.plain)
    }
}
