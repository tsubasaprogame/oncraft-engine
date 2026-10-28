package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 6: разделение выборов по зонам экрана.
 *
 * Экран квеста разделён на две зоны (ACTIVITY-ROADMAP §6.0):
 *  - **пространство · время** — перемещения и завершение дня;
 *  - **действия** — разговоры, предметы, финалы.
 *
 * Главная опасность — **потеря выбора**. Если левая зона рисует только
 * `isSpatial`, а центральная не рисует остальные, игрок застревает на шаге
 * без кнопок. Поэтому здесь проверяется и разбиение, и полнота.
 */
class ChoiceZoneSplitTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun choice(id: String, kind: ChoiceKind? = null) =
        if (kind == null) Choice(id = id, text = id)
        else mapper.readValue("""{"id":"$id","text":"$id","kind":"$kind"}""", Choice::class.java)

    // ── 1. Дефолт и обратная совместимость ───────────────────────────────

    @Test
    fun `choice without kind defaults to AUTO and lands in actions`() {
        val c = choice("talk")

        assertEquals(ChoiceKind.AUTO, c.kind)
        assertFalse(c.isSpatial, "Старый контент должен остаться в зоне действий")
    }

    @Test
    fun `old json without kind field parses`() {
        val c = mapper.readValue(
            """{"id":"old","text":"Старый выбор","nextStepId":"end"}""",
            Choice::class.java,
        )

        assertEquals(ChoiceKind.AUTO, c.kind)
        assertFalse(c.isSpatial)
    }

    @Test
    fun `kind survives json round-trip`() {
        val original = mapper.readValue(
            """{"id":"go","text":"Идти","kind":"MOVE"}""",
            Choice::class.java,
        )
        val back = mapper.readValue(mapper.writeValueAsString(original), Choice::class.java)

        assertEquals(ChoiceKind.MOVE, back.kind)
        assertTrue(back.isSpatial)
    }

    // ── 2. Разбиение по зонам ────────────────────────────────────────────

    @Test
    fun `MOVE goes to the spatial zone`() {
        val move = mapper.readValue("""{"id":"go","text":"Идти","kind":"MOVE"}""", Choice::class.java)
        assertTrue(move.isSpatial)
    }

    @Test
    fun `explicit AUTO stays in actions`() {
        val a = mapper.readValue("""{"id":"x","text":"x","kind":"AUTO"}""", Choice::class.java)
        assertFalse(a.isSpatial)
    }

    @Test
    fun `split preserves every choice`() {
        // Главный страж: сумма зон равна исходному списку по id.
        // Если это сломается, часть кнопок исчезнет с экрана.
        val all = listOf(
            choice("talk_to_npc"),
            choice("go_bar", ChoiceKind.MOVE),
            choice("inspect"),
            choice("finish_day", ChoiceKind.MOVE),
        )

        val spatial = all.filter { it.isSpatial }
        val actions = all.filterNot { it.isSpatial }

        assertEquals(all.map { it.id }.sorted(), (spatial + actions).map { it.id }.sorted())
        assertEquals(2, spatial.size)
        assertEquals(2, actions.size)
        assertTrue(spatial.isEmpty() || spatial.none { it.id == "talk_to_npc" })
    }

    @Test
    fun `empty choice list splits into two empty lists`() {
        val all = emptyList<Choice>()

        assertTrue(all.filter { it.isSpatial }.isEmpty())
        assertTrue(all.filterNot { it.isSpatial }.isEmpty())
    }

    @Test
    fun `all spatial leaves actions empty`() {
        val all = listOf(choice("a", ChoiceKind.MOVE), choice("b", ChoiceKind.MOVE))

        assertEquals(2, all.count { it.isSpatial })
        assertEquals(0, all.count { !it.isSpatial })
    }

    @Test
    fun `all actions leaves spatial empty`() {
        val all = listOf(choice("a"), choice("b"))

        assertEquals(0, all.count { it.isSpatial })
        assertEquals(2, all.count { !it.isSpatial })
    }
}
