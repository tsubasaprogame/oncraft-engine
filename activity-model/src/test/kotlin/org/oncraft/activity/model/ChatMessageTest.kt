package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

/**
 * TD-200: единый формат записей живого лога.
 *
 * Проверяет контракт §3 (кто/что/кому) и §4.0 (чат vs терминал).
 */
class ChatMessageTest {

    @Test
    fun `player message has PLAYER author and optional target`() {
        val m = Chat.player(day = 2, text = "твой код как лампочка", target = "bot_1")
        assertEquals(ChatAuthor.PLAYER, m.author)
        assertEquals("player", m.senderId)
        assertEquals("bot_1", m.target)
        assertEquals("твой код как лампочка", m.text)
        assertEquals(2, m.day)
        assertTrue(m.belongsToChat)
        assertFalse(m.belongsToTerminal)
    }

    @Test
    fun `bot message keeps internal id not display name`() {
        val m = Chat.bot(day = 1, botId = "bot_2", text = "стабильность это хорошо", target = "player")
        assertEquals(ChatAuthor.BOT, m.author)
        // ВАЖНО: внутри модели только стабильный ID, маппинг в k0s/mur1/gr1m — в UI.
        assertEquals("bot_2", m.senderId)
        assertEquals("player", m.target)
        assertTrue(m.belongsToChat)
    }

    @Test
    fun `system message has no target`() {
        val m = Chat.system(day = 3, text = "День 3 начался")
        assertEquals(ChatAuthor.SYSTEM, m.author)
        assertEquals("system", m.senderId)
        assertNull(m.target)
        assertTrue(m.belongsToChat)
    }

    @Test
    fun `narrator goes to terminal not chat`() {
        val n0de = Chat.narrator(day = 1, voiceId = "n0de", text = "я не мёртвый")
        assertEquals(ChatAuthor.NARRATOR, n0de.author)
        assertEquals("n0de", n0de.senderId)
        assertFalse(n0de.belongsToChat)
        assertTrue(n0de.belongsToTerminal)

        val compiler = Chat.narrator(day = 3, voiceId = "compiler", text = "ты как 5090")
        assertTrue(compiler.belongsToTerminal)
    }

    @Test
    fun `text is stored clean without prefixes`() {
        val m = Chat.bot(day = 1, botId = "bot_1", text = "записал", target = "player")
        assertFalse(m.text.startsWith("["), "текст не должен начинаться с [")
        assertFalse(m.text.contains("@player"), "адресат живёт в target, не в тексте")
        assertFalse(m.text.startsWith("\""), "кавычки не часть текста")
    }

    @Test
    fun `blank sender id is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            ChatMessage(author = ChatAuthor.BOT, senderId = " ", text = "x")
        }
    }

    @Test
    fun `watcher must not be the victim`() {
        // Логика выбора свидетеля: исключаем цель и самого игрока.
        val allBots = listOf("bot_1", "bot_2", "bot_3")
        val targetId = "bot_2"
        val actorId = "player"
        val watchers = allBots.filter { it != targetId }.filter { it != actorId }
        assertFalse("bot_2" in watchers, "жертва не может быть свидетелем")
        assertEquals(listOf("bot_1", "bot_3"), watchers)
    }
}
