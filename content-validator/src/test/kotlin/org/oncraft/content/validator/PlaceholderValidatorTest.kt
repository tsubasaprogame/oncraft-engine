package org.oncraft.content.validator

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 6: валидатор плейсхолдеров.
 *
 * Опечатка `{credits_total}` не должна доживать до игрока: он увидит
 * фигурные скобки и решит, что игра сломана. Ловится на загрузке контента.
 *
 * Валидатор проверяет **форму**, а не данные: отсутствие репутации
 * у конкретного игрока — состояние мира, а не ошибка контента.
 */
class PlaceholderValidatorTest {

    private fun activityOf(vararg steps: Step) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList(),
        source = ActivitySource.STATION,
    )

    private fun sceneStep(text: String) = Step(
        id = "s1",
        condition = Condition(type = ConditionType.CHOICE),
        sceneText = text,
    )

    // ── 1. Корректные плейсхолдеры проходят ──────────────────────────────

    @Test
    fun `valid placeholders produce no issues`() {
        val act = activityOf(
            sceneStep("На счету {credits}, день {day}, выгорание {stat:burnout}, репутация {rep:pirates}."),
        )

        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    @Test
    fun `flag item and name are valid`() {
        val act = activityOf(
            sceneStep("{flag:tutorial_done} {item:red_card} {name:npc:sidorov} {name:faction:pirates}"),
        )

        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    @Test
    fun `plain text is valid`() {
        val act = activityOf(sceneStep("Тело. Кровь. И пятно, которое не кровь."))
        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    // ── 2. Опечатки ловятся ──────────────────────────────────────────────

    @Test
    fun `unknown placeholder is an error`() {
        val act = activityOf(sceneStep("На счету {credits_total} кредитов"))
        val issues = PlaceholderValidator.validate(act)

        assertEquals(1, issues.size)
        assertEquals(Severity.ERROR, issues.single().severity)
        assertEquals("{credits_total}", issues.single().value)
        assertTrue(issues.single().message.contains("неизвестный"), issues.single().message)
    }

    @Test
    fun `placeholder without required argument is an error`() {
        val act = activityOf(sceneStep("{rep}"))
        val issues = PlaceholderValidator.validate(act)

        assertEquals(1, issues.size, "rep без аргумента должен ловиться")
        assertTrue(issues.single().message.contains("требует аргумент"))
    }

    @Test
    fun `placeholder with forbidden argument is an error`() {
        val act = activityOf(sceneStep("{credits:any}"))
        val issues = PlaceholderValidator.validate(act)

        assertEquals(1, issues.size)
        assertTrue(issues.single().message.contains("не принимает аргумент"))
    }

    @Test
    fun `name without kind is an error`() {
        assertNotNull(PlaceholderValidator.problemOf("name:sidorov"))
    }

    @Test
    fun `name with unknown kind is an error`() {
        val message = PlaceholderValidator.problemOf("name:ship:fregat")
        assertNotNull(message)
        assertTrue(message!!.contains("неизвестный вид"), message)
    }

    @Test
    fun `name without id is an error`() {
        assertNotNull(PlaceholderValidator.problemOf("name:npc:"))
    }

    @Test
    fun `empty placeholder is an error`() {
        assertNotNull(PlaceholderValidator.problemOf("  "))
    }

    // ── 3. Что НЕ является ошибкой ───────────────────────────────────────

    @Test
    fun `missing data is not a content error`() {
        // У игрока может не быть репутации с пиратами — это состояние,
        // а не дефект текста.
        val act = activityOf(sceneStep("{rep:unknown_faction_who_cares}"))
        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    @Test
    fun `plain braces without placeholder syntax are ignored`() {
        // Сломанная скобка без пары не считается плейсхолдером.
        val act = activityOf(sceneStep("Начало {credits"))
        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    @Test
    fun `escaped braces are not checked`() {
        val act = activityOf(sceneStep("Литерал {{credits_total}} не подставляется"))
        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    // ── 4. Обход всех текстовых полей ────────────────────────────────────

    @Test
    fun `issues are reported in choices`() {
        val act = activityOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.CHOICE),
                choices = listOf(
                    Choice(id = "c1", text = "Заплатить {credits_total}", nextStepId = null),
                ),
            ),
        )
        val issues = PlaceholderValidator.validate(act)

        assertEquals(1, issues.size)
        assertTrue(issues.single().field.contains("c1"), issues.single().field)
    }

    @Test
    fun `issues are reported in author lines and variants`() {
        val act = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(sceneStep("ok")),
            source = ActivitySource.STATION,
            authorLines = mapOf("d1" to "у вас {credits_total}"),
            daySceneVariants = mapOf("d1.x" to "и {bad_one}"),
        )
        val issues = PlaceholderValidator.validate(act)

        assertEquals(2, issues.size, "Оба поля должны проверяться: ${issues.map { it.field }}")
        assertTrue(issues.any { it.field.startsWith("authorLines") })
        assertTrue(issues.any { it.field.startsWith("daySceneVariants") })
    }

    @Test
    fun `valid placeholder helper returns null`() {
        assertNull(PlaceholderValidator.problemOf("credits"))
        assertNull(PlaceholderValidator.problemOf("stat:burnout"))
        assertNull(PlaceholderValidator.problemOf("name:npc:sidorov"))
        assertNull(PlaceholderValidator.problemOf("name:faction:pirates"))
    }

    // ── ACTIVITY Фаза 6: условные блоки ────────────────────────────

    @Test
    fun `closed conditional block is not an error`() {
        val act = activityOf(
            sceneStep("Пришёл. {if flag:lied}Смотрит с подозрением.{/if} Конец."),
        )

        assertTrue(PlaceholderValidator.validate(act).isEmpty())
    }

    @Test
    fun `unclosed conditional block is an error`() {
        // Игрок увидел бы обрезанный текст — ловим при загрузке.
        val act = activityOf(sceneStep("Начало {if flag:lied}хвост без закрытия"))
        val issues = PlaceholderValidator.validate(act)

        assertEquals(1, issues.size)
        assertEquals(Severity.ERROR, issues.single().severity)
        assertTrue(issues.single().message.contains("не закрыт"))
    }

    @Test
    fun `conditional without argument is an error`() {
        val act = activityOf(sceneStep("{if flag}текст{/if}"))

        assertEquals(1, PlaceholderValidator.validate(act).size)
    }

    @Test
    fun `placeholders inside a block are still validated`() {
        val act = activityOf(sceneStep("{if flag:x}У тебя {credits_TYPO}.{/if}"))
        val issues = PlaceholderValidator.validate(act)

        assertEquals(1, issues.size, "Опечатка внутри блока тоже должна ловиться")
        assertTrue(issues.single().value.contains("credits_TYPO"))
    }
}
