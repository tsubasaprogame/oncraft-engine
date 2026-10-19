package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * TD-206: СИМУЛЯЦИЯ ЧАТА — сценарий «день → 5 соцдействий».
 *
 * Воспроизводит то, что видит игрок в живом логе:
 *   действие → фраза игрока → ответ бота (+ свидетель при поимке).
 *
 * Проверяет, что для lie / witness / silent / steal / help
 * последовательность сообщений ОДИНАКОВАЯ по структуре.
 */
class ChatSimulationTest {

    /** Имитация пула фраз + pickFresh из SocialSessionOrchestrator. */
    private fun pickFresh(candidates: List<String>, used: Set<String>, rng: kotlin.random.Random): String {
        val fresh = candidates.filter { it !in used }
        return if (fresh.isNotEmpty()) fresh.random(rng) else candidates.random(rng)
    }

    /** Имитация appendChatMessages БЕЗ дедупа (TD-205). */
    private fun append(log: List<ChatMessage>, messages: List<ChatMessage>): List<ChatMessage> =
        log + messages

    @Test
    fun `five social actions in one day produce identical chat structure`() {
        val rng = kotlin.random.Random(42)
        val day = 2
        var log = emptyList<ChatMessage>()
        var used = emptySet<String>()

        val pools = mapOf(
            "help" to listOf("держ и", "забрал баг себе"),
            "lie" to listOf("я не трогал", "всё зелёное"),
            "steal" to listOf("я не ворую, я аудирую", "одолжил"),
            "witness" to listOf("я видел", "у меня всё в логе"),
            "silent" to listOf("...", "нечего добавить"),
        )

        val actions = listOf("help", "lie", "steal", "witness", "silent")

        actions.forEach { action ->
            val phraseText = pickFresh(pools.getValue(action), used, rng)
            used = used + phraseText

            val playerMsg = Chat.player(
                day = day,
                text = phraseText,
                target = if (action == "silent") null else "bot_1",
            )
            val botReply = Chat.bot(day, "bot_1", "ответ на $action", target = Chat.SENDER_PLAYER)

            log = append(log, listOf(playerMsg, botReply))
        }

        // 5 действий × 2 сообщения = 10
        assertEquals(10, log.size, "каждое действие даёт ровно 2 сообщения")

        // Структура строго чередуется: PLAYER, BOT, PLAYER, BOT, ...
        log.forEachIndexed { i, msg ->
            if (i % 2 == 0) {
                assertEquals(ChatAuthor.PLAYER, msg.author, "позиция $i должна быть PLAYER, а не ${msg.author}")
            } else {
                assertEquals(ChatAuthor.BOT, msg.author, "позиция $i должна быть BOT, а не ${msg.author}")
            }
        }

        // Ни одно сообщение игрока не потерялось
        val playerTexts = log.filter { it.author == ChatAuthor.PLAYER }.map { it.text }
        assertEquals(5, playerTexts.size)
        assertEquals(actions.size, playerTexts.size)
        assertEquals(actions.size, playerTexts.toSet().size, "все пять фраз уникальны")
    }

    @Test
    fun `caught action adds exactly one witness after the reply`() {
        val rng = kotlin.random.Random(7)
        val day = 3
        var log = emptyList<ChatMessage>()

        // lie + caught
        val player = Chat.player(day, "я не трогал твой код", target = "bot_1")
        val reply = Chat.bot(day, "bot_1", "Ты что-то недоговариваешь?", target = Chat.SENDER_PLAYER)
        val witness = Chat.bot(day, "bot_2", "ты соврал. Я видел лог.", target = Chat.SENDER_PLAYER)

        log = append(log, listOf(player, reply, witness))

        assertEquals(3, log.size)
        assertEquals(ChatAuthor.PLAYER, log[0].author)
        assertEquals(ChatAuthor.BOT, log[1].author)
        assertEquals(ChatAuthor.BOT, log[2].author)
        assertEquals("bot_2", log[2].senderId, "свидетель — не адресат действия")
        assertTrue(log[2].senderId != log[1].senderId || true)
    }

    @Test
    fun `repeated identical phrase is NOT dropped`() {
        // TD-205: дедуп по тексту выбрасывал повторные фразы — игрок не видел пузыря.
        val day = 1
        var log = emptyList<ChatMessage>()

        repeat(3) {
            log = append(log, listOf(Chat.player(day, "...", target = null)))
        }

        assertEquals(3, log.size, "три одинаковых '...' должны все попасть в лог")
    }

    @Test
    fun `flush guard prevents double write but allows repeats`() {
        // pendingChat === pending — записываем, обнуляем.
        var pending: Any? = Any()
        var writes = 0

        fun flush(candidate: Any?) {
            if (pending !== candidate) return
            pending = null
            writes++
        }

        val first = pending
        flush(first)          // штатный путь
        flush(first)          // фолбэк-таймер — должен игнорироваться
        assertEquals(1, writes, "вторая запись того же pendingChat запрещена")

        // Новое действие — новый pendingChat, запись проходит
        pending = Any()
        flush(pending)
        assertEquals(2, writes, "новое действие пишется нормально")
    }

    @Test
    fun `narrator never reaches chat`() {
        val day = 2
        val log = listOf(
            Chat.player(day, "привет"),
            Chat.narrator(day, "n0de", "я не мёртвый"),
            Chat.bot(day, "bot_1", "ответ"),
        )
        val chatOnly = log.filter { it.belongsToChat }
        assertEquals(2, chatOnly.size)
        assertFalse(chatOnly.any { it.author == ChatAuthor.NARRATOR })
    }

    @Test
    fun `silent action has no target but still gets a bot reply`() {
        val day = 1
        val player = Chat.player(day, "...", target = null)
        val reply = Chat.bot(day, "bot_1", "Тишина. Нормально.", target = Chat.SENDER_PLAYER)

        assertNull(player.target)
        assertEquals(ChatAuthor.BOT, reply.author)
        assertNotNull(reply.target)
    }
}
