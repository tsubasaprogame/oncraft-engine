package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 6: контент разделён по двум зонам без потерь.
 *
 * Экран разделён на «пространство · время» (движение, описание) и
 * «действия» (разговоры). Главная ловушка, записанная в §6.0 документа:
 * после разделения сообщение должно **сменить зону, а не исчезнуть**.
 *
 * Здесь проверяется именно это — на модели сообщений и на реальном контенте.
 */
class ContentZoneSplitTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadCorelib(): Activity {
        val file = projectRoot().resolve("content/activities/corelib.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        return mapper.readValue(Files.readString(file, Charsets.UTF_8), Activity::class.java)
    }

    // ── 1. Каждое сообщение принадлежит ровно одной зоне ─────────────────

    @Test
    fun `every author belongs to exactly one zone`() {
        // Если сообщение окажется в обеих зонах — дубль на экране.
        // Если ни в одной — оно потеряно. Ровно одна — норма.
        ChatAuthor.entries.forEach { author ->
            val msg = ChatMessage(author = author, senderId = "who", day = 1, stepId = "step", text = "text")
            val chat = msg.belongsToChat
            val terminal = msg.belongsToTerminal

            assertTrue(chat != terminal, "$author: должен быть ровно в одной зоне, chat=$chat terminal=$terminal")
        }
    }

    @Test
    fun `narrator goes to the terminal zone`() {
        val msg = ChatMessage(author = ChatAuthor.NARRATOR, senderId = "n0de", day = 1, stepId = "s", text = "Голос")

        assertTrue(msg.belongsToTerminal)
        assertFalse(msg.belongsToChat)
    }

    @Test
    fun `player bot and system go to the chat zone`() {
        listOf(ChatAuthor.PLAYER, ChatAuthor.BOT, ChatAuthor.SYSTEM).forEach { author ->
            val msg = ChatMessage(author = author, senderId = "who", day = 1, stepId = "s", text = "text")

            assertTrue(msg.belongsToChat, "$author должен быть в чате")
            assertFalse(msg.belongsToTerminal, "$author не должен попадать в терминал")
        }
    }

    @Test
    fun `real chat log splits without losing a message`() {
        // Реплики одного дня прогоняются через фильтры обеих зон:
        // сумма обязана равняться исходному списку.
        val log: List<ChatMessage> = listOf(
            Chat.player(1, "привет", "s1"),
            Chat.bot(1, "bot_1", "и тебе", "s1"),
            Chat.system(1, "день начался", "s1"),
            Chat.narrator(1, "n0de", "тишина в сети", "s1"),
        )

        val chat = log.filter { it.belongsToChat }
        val terminal = log.filter { it.belongsToTerminal }

        assertEquals(log.size, chat.size + terminal.size, "Ни одно сообщение не должно потеряться")
        assertEquals(3, chat.size)
        assertEquals(1, terminal.size)
    }

    // ── 2. Реальный контент ──────────────────────────────────────────────

    @Test
    fun `corelib has both scene text and narrator voices`() {
        val act = loadCorelib()

        val withScene = act.steps.count { !it.sceneText.isNullOrBlank() }
        assertTrue(withScene > 0, "Сцена должна быть — иначе зоне 1 нечего показывать")
        assertTrue(act.compilerLines.isNotEmpty(), "Голоса n0de — контент зоны «пространство · время»")
    }

    @Test
    fun `corelib moves are marked and do not lose choices`() {
        val act = loadCorelib()
        val all = act.steps.flatMap { it.choices }

        val moves = all.filter { it.isSpatial }
        val actions = all.filterNot { it.isSpatial }

        assertEquals(all.size, moves.size + actions.size, "Кнопки не должны исчезать при разделении")
        assertTrue(moves.isNotEmpty(), "В corelib есть перемещения — иначе разделение не проверено")
        assertTrue(actions.isNotEmpty(), "И есть обычные действия")
    }

    @Test
    fun `corelib stages are not ageing by default`() {
        // Старение включается явно; старый контент не должен начать стареть.
        val act = loadCorelib()

        assertTrue(
            act.stageRules == null || !act.stageRules!!.isEnabled,
            "corelib не объявляет stageRules — квест не должен стариться сам",
        )
    }
}
