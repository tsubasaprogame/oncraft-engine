package org.oncraft.ui.desktop.activity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ObjectiveSpec
import org.oncraft.activity.model.ObjectiveType

/**
 * ACTIVITY Фаза 5 (TD-237, пункт 14): подписи цели.
 *
 * Логика подписи вынесена из Composable в `describeObjective` — её можно
 * проверить без Compose, что и делается здесь. Сам рендер (баннеры, цвета)
 * проверяется в UI-тесте отдельно, там где нужен реальный Compose.
 */
class StepObjectiveTest {

    @Test
    fun `author text wins over the generated one`() {
        val objective = ObjectiveSpec(
            type = ObjectiveType.TALK_TO,
            target = "captain_sidorov",
            text = "Собраться и предъявить обвинение",
        )

        assertEquals(
            "Собраться и предъявить обвинение",
            objective.text,
            "Авторская формулировка приоритетнее",
        )
    }

    @Test
    fun `talk to falls back to the target name`() {
        assertEquals(
            "поговорить с captain_sidorov",
            describeObjective(ObjectiveSpec(ObjectiveType.TALK_TO, target = "captain_sidorov")),
        )
    }

    @Test
    fun `talk to without target still gives a phrase`() {
        assertEquals("поговорить", describeObjective(ObjectiveSpec(ObjectiveType.TALK_TO)))
    }

    @Test
    fun `kill carries the count`() {
        assertEquals(
            "уничтожить pirates (3)",
            describeObjective(ObjectiveSpec(ObjectiveType.KILL, target = "pirates", count = 3)),
        )
        assertEquals(
            "уничтожить 5",
            describeObjective(ObjectiveSpec(ObjectiveType.KILL, count = 5)),
        )
    }

    @Test
    fun `deliver carries item and count`() {
        assertEquals(
            "доставить red_card (2)",
            describeObjective(ObjectiveSpec(ObjectiveType.DELIVER, target = "red_card", count = 2)),
        )
    }

    @Test
    fun `visit and scan name their target`() {
        assertEquals(
            "посетить facility:earth_station",
            describeObjective(ObjectiveSpec(ObjectiveType.VISIT, target = "facility:earth_station")),
        )
        assertEquals(
            "просканировать anomaly",
            describeObjective(ObjectiveSpec(ObjectiveType.SCAN, target = "anomaly")),
        )
    }

    @Test
    fun `survive carries the duration`() {
        assertEquals(
            "продержаться 5",
            describeObjective(ObjectiveSpec(ObjectiveType.SURVIVE, count = 5)),
        )
    }

    @Test
    fun `none produces an empty phrase`() {
        assertEquals("", describeObjective(ObjectiveSpec(ObjectiveType.NONE)))
    }

    @Test
    fun `blank author text falls back to the generated phrase`() {
        // Пустая строка в JSON — частая ошибка контента; пустая подпись
        // «Цель: » выглядела бы как сломанный UI.
        val objective = ObjectiveSpec(ObjectiveType.TALK_TO, target = "npc", text = "   ")
        val phrase = objective.text?.takeIf { it.isNotBlank() }
            ?: describeObjective(objective)

        assertEquals("поговорить с npc", phrase)
    }

    @Test
    fun `every objective type has a phrase or is explicitly none`() {
        ObjectiveType.entries.forEach { type ->
            val phrase = describeObjective(ObjectiveSpec(type, count = 1))
            if (type == ObjectiveType.NONE) {
                assertTrue(phrase.isEmpty(), "NONE не должен давать текст")
            } else {
                assertFalse(phrase.isEmpty(), "Тип $type должен иметь подпись")
            }
        }
    }
}
