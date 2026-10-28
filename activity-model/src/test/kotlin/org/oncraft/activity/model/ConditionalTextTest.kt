package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 6: условные блоки `{if flag:x}…{/if}`.
 *
 * Блок решает, **какой кусок текста существует**, а плейсхолдеры внутри
 * подставляются обычным путём.
 *
 * Главный риск — показать секретный текст при опечатке. Поэтому
 * нераспознанное условие даёт `null` и блок **не показывается**,
 * а не считается выполненным.
 */
class ConditionalTextTest {

    private fun ctx(
        flags: Map<String, Boolean> = emptyMap(),
        items: Map<String, Int> = emptyMap(),
    ) = object : PlaceholderContext {
        override fun credits(): Long? = null
        override fun reputation(factionId: String): Int? = null
        override fun flag(flag: String): Boolean? = flags[flag]
        override fun item(itemId: String): Int? = items[itemId]
        override fun stat(statId: String): Int? = null
        override fun day(): Int? = null
        override fun npcName(npcId: String): String? = null
        override fun factionName(factionId: String): String? = null
    }

    private fun expand(t: String, c: PlaceholderContext) = PlaceholderResolver.expandConditionals(t, c)

    // ── 1. Флаг ──────────────────────────────────────────────────────────

    @Test
    fun `block is kept when the flag is set`() {
        val result = expand(
            "Пришёл. {if flag:lied}Оксана смотрит с подозрением.{/if} Конец.",
            ctx(flags = mapOf("lied" to true)),
        )

        assertEquals("Пришёл. Оксана смотрит с подозрением. Конец.", result.text)
        assertFalse(result.hasBroken)
    }

    @Test
    fun `block is dropped when the flag is not set`() {
        val result = expand(
            "Пришёл. {if flag:lied}Оксана смотрит с подозрением.{/if} Конец.",
            ctx(flags = mapOf("lied" to false)),
        )

        assertEquals("Пришёл.  Конец.", result.text)
    }

    @Test
    fun `unknown flag hides the block instead of showing it`() {
        // Опечатка в имени флага не должна раскрывать секрет.
        val result = expand("{if flag:liedd}СЕКРЕТ{/if}", ctx(flags = mapOf("lied" to true)))

        assertEquals("", result.text)
        assertTrue(result.hasBroken, "Неизвестное условие обязано попасть в диагностику")
    }

    // ── 2. Без флага и плейсхолдеры внутри ───────────────────────────────

    @Test
    fun `placeholders inside the block are resolved`() {
        val c = object : PlaceholderContext {
            override fun credits() = 350L
            override fun reputation(factionId: String): Int? = null
            override fun flag(flag: String): Boolean? = true
            override fun item(itemId: String): Int? = null
            override fun stat(statId: String): Int? = null
            override fun day(): Int? = null
            override fun npcName(npcId: String): String? = null
            override fun factionName(factionId: String): String? = null
        }
        val resolved = PlaceholderResolver.resolve("{if flag:x}У тебя {credits} кредитов.{/if}", c)

        assertEquals("У тебя 350 кредитов.", resolved.plain)
    }

    @Test
    fun `text outside the block is untouched`() {
        val resolved = PlaceholderResolver.resolve(
            "Начало. {if flag:x}Да.{/if} Конец.",
            ctx(flags = mapOf("x" to false)),
        )
        assertEquals("Начало.  Конец.", resolved.plain)
    }

    @Test
    fun `several blocks in one text`() {
        val result = expand(
            "{if flag:a}A{/if}середина{if flag:b}B{/if}",
            ctx(flags = mapOf("a" to true, "b" to false)),
        )
        assertEquals("Aсередина", result.text)
    }

    // ── 3. Предмет как условие ───────────────────────────────────────────

    @Test
    fun `item condition uses presence`() {
        val has = expand("{if item:red_card}Есть карта{/if}", ctx(items = mapOf("red_card" to 2)))
        assertEquals("Есть карта", has.text)

        val none = expand("{if item:red_card}Есть карта{/if}", ctx(items = mapOf("red_card" to 0)))
        assertEquals("", none.text)
    }

    // ── 4. Битые конструкции ─────────────────────────────────────────────

    @Test
    fun `unclosed block is reported not rendered`() {
        // Без {/if} текст не должен дойти до игрока как сырая разметка.
        val result = expand("Начало {if flag:x}хвост без закрытия", ctx(flags = mapOf("x" to true)))

        assertEquals("Начало ", result.text)
        assertTrue(result.hasBroken)
    }

    @Test
    fun `condition without argument is broken`() {
        val result = expand("{if flag}текст{/if}", ctx(flags = mapOf("flag" to true)))

        assertEquals("", result.text)
        assertTrue(result.hasBroken)
    }

    @Test
    fun `text without blocks passes through`() {
        val result = expand("Обычный текст без условий.", ctx())

        assertEquals("Обычный текст без условий.", result.text)
        assertFalse(result.hasBroken)
    }

    @Test
    fun `nested block is not supported and does not crash`() {
        // Вложенность не поддерживается намеренно: это усложнило бы разбор
        // и легко даёт «полу-раскрытый» текст. Главное — не падать.
        val result = expand("{if flag:a}внешний {if flag:b}внутренний{/if}{/if}", ctx(flags = mapOf("a" to true, "b" to true)))

        assertTrue(result.text.isNotEmpty() || result.hasBroken)
    }

    // ── 5. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `plain placeholders still work`() {
        val resolved = PlaceholderResolver.resolve("Строка без условий", ctx())

        assertEquals("Строка без условий", resolved.plain)
        assertFalse(resolved.hasUnknown)
    }
}
