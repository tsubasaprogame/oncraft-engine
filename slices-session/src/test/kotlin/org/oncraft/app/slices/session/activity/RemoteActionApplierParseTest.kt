package org.oncraft.app.slices.session.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Разбор полезной нагрузки сетевых действий коопа.
 *
 * ## Что проверяется и почему
 *
 * Сетевой слой передаёт действие строкой `action` и строкой `payload`.
 * Если разбор окажется слишком строгим, ходы будут теряться на ровном
 * месте; если слишком мягким — кривое сообщение уронит обработку всей
 * пачки, и остальные действия не применятся.
 *
 * Поэтому проверяется ровно граница: корректный JSON разбирается,
 * мусор отвергается значением `null`, лишние ключи не мешают.
 *
 * Сам [RemoteActionApplier.applyBatch] здесь не вызывается: он требует
 * живой [ActivitySlices] с движком, реестром и состоянием игрока.
 * Это проверяется интеграционно, а не юнит-тестом разбора.
 */
class RemoteActionApplierParseTest {

    @Test
    fun `flat object parses into fields`() {
        val parsed = RemoteActionApplier.parse("""{"activityId":"q","choiceId":"c1"}""")

        assertEquals("q", parsed?.get("activityId"))
        assertEquals("c1", parsed?.get("choiceId"))
    }

    @Test
    fun `extra keys are kept but do not break parsing`() {
        val parsed = RemoteActionApplier.parse(
            """{"activityId":"q","value":"42","unknown":"x"}""",
        )

        assertEquals("q", parsed?.get("activityId"))
        assertEquals("42", parsed?.get("value"))
        assertEquals("x", parsed?.get("unknown"))
    }

    @Test
    fun `non object payload is rejected`() {
        assertNull(RemoteActionApplier.parse("not json"))
        assertNull(RemoteActionApplier.parse("[\"a\"]"))
        assertNull(RemoteActionApplier.parse(""))
    }

    @Test
    fun `empty object yields an empty map`() {
        val parsed = RemoteActionApplier.parse("{}")

        assertTrue(parsed != null, "пустой объект — валидный JSON, а не мусор")
        assertTrue(parsed.isEmpty(), "полей в нём нет")
    }

    @Test
    fun `unterminated object is rejected`() {
        assertNull(RemoteActionApplier.parse("""{"activityId":"q""""))
    }

    @Test
    fun `surrounding whitespace is tolerated`() {
        val parsed = RemoteActionApplier.parse("""  {"activityId":"q"}  """)
        assertEquals("q", parsed?.get("activityId"))
    }

    @Test
    fun `batch limit matches the render bridge command gate`() {
        // Два слоя не должны расходиться в пределе: иначе на одном
        // и том же всплеске игрок увидит разное поведение.
        assertEquals(1024, RemoteActionApplier.MAX_BATCH)
    }

    @Test
    fun `action names are stable wire values`() {
        // Имена уходят по сети: менять их нельзя без смены схемы,
        // иначе старый клиент перестанет понимать новый.
        assertEquals("activity.choose", RemoteActionApplier.CHOOSE_STEP)
        assertEquals("activity.input", RemoteActionApplier.SUBMIT_INPUT)
        assertEquals("activity.minigame", RemoteActionApplier.COMPLETE_MINIGAME)
        assertEquals("activity.accept", RemoteActionApplier.ACCEPT_ACTIVITY)
        assertEquals("activity.abandon", RemoteActionApplier.ABANDON_ACTIVITY)
    }
}
