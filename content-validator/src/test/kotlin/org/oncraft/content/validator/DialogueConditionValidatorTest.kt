package org.oncraft.content.validator

import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueCondition
import org.oncraft.dialogue.model.DialogueNode
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Условия диалога должны быть распознаны движком.
 *
 * ## Почему это важно
 *
 * `DialogueEngine.isConditionMet` для **неизвестного** выражения
 * возвращает `true`. То есть опечатка не закрывает реплику —
 * она открывает её всем. Автор этого не заметит: в игре просто
 * появляется лишняя строка.
 */
class DialogueConditionValidatorTest {

    private fun dialogue(expression: String): Dialogue = Dialogue(
        id = "test",
        startNodeId = "n1",
        nodes = mapOf(
            "n1" to DialogueNode(
                id = "n1",
                text = "hi",
                choices = listOf(
                    DialogueChoice(
                        id = "c1",
                        text = "pick",
                        nextNodeId = null,
                        conditions = listOf(DialogueCondition(expression = expression)),
                    ),
                ),
            ),
        ),
    )

    private fun errorsFor(expression: String): List<ValidationIssue> =
        DialogueValidator().validate(
            listOf(dialogue(expression)),
            ContentSnapshot(
                systemIds = emptySet(),
                planetIds = emptySet(),
                facilityIds = emptySet(),
                factionIds = emptySet(),
                blueprintIds = emptySet(),
                dialogueIds = setOf("test"),
            ),
        ).issues.filter { it.severity == Severity.ERROR }

    @Test
    fun `known prefixes pass`() {
        listOf(
            "flag.tutorial_done",
            "dialogue.intro",
            "activity.active.patrol_sol",
            "activity.ready.patrol_sol",
            "!activity.active.patrol_sol",
        ).forEach { expr ->
            assertTrue(errorsFor(expr).isEmpty(), "ложная ошибка на '$expr'")
        }
    }

    @Test
    fun `typo in flag prefix is an error`() {
        // Главный случай: `falgs.` вместо `flag.`. Движок считает такое
        // условие выполненным — реплика открыта всем.
        val issues = errorsFor("falgs.tutorial_done")
        assertEquals(1, issues.size, "опечатка не поймана")
        assertTrue(issues.single().message.contains("falgs"), "нет выражения в сообщении")
    }

    @Test
    fun `unknown prefix is an error`() {
        assertTrue(errorsFor("quest.done").isNotEmpty(), "неизвестный префикс пропущен")
    }

    @Test
    fun `negated typo is still an error`() {
        assertTrue(errorsFor("!falgs.tutorial_done").isNotEmpty(), "опечатка под ! пропущена")
    }

    @Test
    fun `real content has no unknown conditions`() {
        // Контроль на живом контенте: все выражения в content/dialogues
        // должны быть известны движку.
        val root = generateSequence(java.nio.file.Path.of("").toAbsolutePath()) { it.parent }
            .firstOrNull { it.resolve("settings.gradle.kts").toFile().exists() }
            ?: return
        val dir = root.resolve("content").resolve("dialogues").toFile()
        if (!dir.exists()) return

        val expressions = mutableListOf<String>()
        val re = Regex("\"expression\"\\s*:\\s*\"([^\"]+)\"")
        (dir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }.forEach { file ->
            re.findAll(file.readText()).forEach { expressions += it.groupValues[1] }
        }
        if (expressions.isEmpty()) return

        val known = listOf("flag.", "dialogue.", "activity.active.", "activity.ready.")
        expressions.forEach { expr ->
            val bare = expr.removePrefix("!").trim()
            assertTrue(
                known.any { bare.startsWith(it) },
                "в контенте неизвестное условие: '$expr'",
            )
        }
    }
}
