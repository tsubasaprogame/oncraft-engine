package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RichTextTest {

    private val ctx = object : PlaceholderContext {
        override fun credits(): Long = 350
        override fun reputation(factionId: String): Int =
            if (factionId == "pirates") -25 else 5
        override fun flag(flag: String): Boolean = flag == "tutorial_done"
        override fun item(itemId: String): Int = if (itemId == "red_card") 1 else 0
        override fun stat(statId: String): Int? = if (statId == "burnout") 7 else null
        override fun day(): Int = 12
        override fun npcName(npcId: String): String? = if (npcId == "sidorov") "Сидоров" else null
        override fun factionName(factionId: String): String? = if (factionId == "pirates") "Пираты" else null
    }

    @Test
    fun `every fragment kind maps to a semantic token`() {
        val text = RichText.fromResolved(
            PlaceholderResolver.resolve(
                "У вас {credits} кр, репутация {rep:pirates}, стат {stat:burnout}, " +
                    "флаг {flag:tutorial_done}, предмет {item:red_card}, " +
                    "имя {name:npc:sidorov}, день {day}.",
                ctx,
            ),
        )
        val byToken = text.segments.associateBy { it.token }
        assertEquals(RichTextToken.CREDITS, byToken.getValue(RichTextToken.CREDITS).token)
        assertTrue(byToken.getValue(RichTextToken.CREDITS).bold)
        assertEquals("350", byToken.getValue(RichTextToken.CREDITS).text)
        assertEquals(RichTextToken.REPUTATION_NEGATIVE, byToken.getValue(RichTextToken.REPUTATION_NEGATIVE).token)
        assertTrue(byToken.getValue(RichTextToken.REPUTATION_NEGATIVE).bold)
        assertEquals("7", byToken.getValue(RichTextToken.STAT).text)
        assertEquals("да", byToken.getValue(RichTextToken.FLAG).text)
        assertEquals("есть", byToken.getValue(RichTextToken.ITEM).text)
        assertTrue(byToken.getValue(RichTextToken.NAME).bold)
        assertEquals("Сидоров", byToken.getValue(RichTextToken.NAME).text)
        assertEquals("12", byToken.getValue(RichTextToken.DAY).text)
    }

    @Test
    fun `positive reputation is not negative`() {
        val text = RichText.fromResolved(PlaceholderResolver.resolve("{rep:merchants}", ctx))
        assertEquals(listOf(RichTextSegment("+5", RichTextToken.REPUTATION, true)), text.segments)
    }

    @Test
    fun `plain text stays byte for byte equal including unknown and escapes`() {
        for (template in listOf(
            "Обычный текст.",
            "Бюджет {credits_total}.",
            "Литеральные {{credits}} скобки.",
            "Условие {if flag:tutorial_done}включено{/if}.",
        )) {
            val resolved = PlaceholderResolver.resolve(template, ctx)
            val rich = RichText.fromResolved(resolved)
            assertEquals(resolved.plain, rich.plain)
        }
    }

    @Test
    fun `unknown placeholder keeps literal text and unknown token`() {
        val rich = RichText.fromResolved(PlaceholderResolver.resolve("{credits_total}", ctx))
        assertEquals("{credits_total}", rich.plain)
        assertEquals(listOf(RichTextSegment("{credits_total}", RichTextToken.UNKNOWN)), rich.segments)
        assertEquals("unknown", RichTextToken.UNKNOWN.wire)
    }

    @Test
    fun `adjacent equal segments merge and empty segments drop`() {
        val resolved = ResolvedText(
            fragments = listOf(
                ResolvedFragment("a", FragmentKind.PLAIN),
                ResolvedFragment("b", FragmentKind.PLAIN),
                ResolvedFragment("", FragmentKind.CREDITS),
                ResolvedFragment("!", FragmentKind.PLAIN),
            ),
        )
        val rich = RichText.fromResolved(resolved)
        assertEquals(listOf(RichTextSegment("ab!", RichTextToken.DEFAULT)), rich.segments)
        assertEquals(resolved.plain, rich.plain)
    }

    @Test
    fun `plain default detection and wire token fallback`() {
        assertTrue(RichText.plain("Привет").isPlainDefault)
        assertTrue(RichText.EMPTY.isPlainDefault)
        assertFalse(RichText.fromResolved(PlaceholderResolver.resolve("{credits}", ctx)).isPlainDefault)
        assertFalse(RichText(listOf(RichTextSegment("x", bold = true))).isPlainDefault)

        assertEquals(RichTextToken.DEFAULT, RichTextToken.fromWire("unknown_future_token"))
        assertEquals(RichTextToken.REPUTATION_NEGATIVE, RichTextToken.fromWire("reputation_negative"))
    }
}
