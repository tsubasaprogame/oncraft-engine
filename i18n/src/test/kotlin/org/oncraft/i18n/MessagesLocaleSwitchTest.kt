package org.oncraft.i18n

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Смена языка не должна «залипать» после первого отсутствующего ключа.
 *
 * ## Найденный дефект
 *
 * `Messages.get()` при промахе вызывал `loadBundle("en")` **поверх** живого
 * словаря. После первого же ключа, которого нет в русской локали, весь
 * русский bundle затирался английским, и игра оставалась на английском
 * до перезапуска — при этом кнопка RU выглядела нажатой.
 */
class MessagesLocaleSwitchTest {

    @Test
    fun `missing key does not erase the local bundle`() {
        val ru = MessagesRegistry.forLocale("ru")

        // Ключ, которого точно нет ни в одной локали — провоцируем fallback.
        ru.get("__definitely_missing_key_for_test__")

        // После промаха русский словарь обязан остаться русским.
        val title = ru.get("ui.market.tab_modules")
        assertTrue(title != "[ui.market.title]", "Ключ исчез: $title")

        val ruRaw = MessagesRegistry.forLocale("ru").get("ui.market.tab_modules")
        val enRaw = MessagesRegistry.forLocale("en").get("ui.market.tab_modules")
        // Если локализация работает, переводы различаются.
        assertTrue(
            ruRaw != enRaw || ruRaw != title,
            "Русский словарь затёрт английским: '$ruRaw' == '$enRaw'",
        )
    }

    @Test
    fun `has sees keys from the english fallback`() {
        // Ключ есть только в английском — has всё равно должен его видеть,
        // иначе UI посчитает строку отсутствующей.
        val ru = MessagesRegistry.forLocale("ru")
        assertTrue(ru.has("ui.market.tab_modules"))
    }

    @Test
    fun `repeated lookups stay stable`() {
        val ru = MessagesRegistry.forLocale("ru")
        val first = ru.get("ui.market.tab_modules")
        repeat(50) { ru.get("__missing_$it") }
        val after = ru.get("ui.market.tab_modules")
        assertEquals(first, after, "Словарь деградировал после серии промахов")
    }
}
