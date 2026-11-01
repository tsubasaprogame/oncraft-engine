package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ACTIVITY Фаза 4a, этап 1: инвентарь квеста и источники предметов.
 *
 * Покрывает модель без UI: хранилище, идемпотентность, обратную
 * совместимость JSON.
 */
class QuestInventoryTest {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    // ── ItemSource ──────────────────────────────────────────────────────

    @Test
    fun `ItemSource parses from JSON ids`() {
        assertEquals(ItemSource.QUEST, ItemSource.fromIdOrNull("quest"))
        assertEquals(ItemSource.PLAYER, ItemSource.fromIdOrNull("player"))
        assertEquals(ItemSource.SHIP, ItemSource.fromIdOrNull("ship"))
    }

    @Test
    fun `ItemSource is case insensitive`() {
        assertEquals(ItemSource.QUEST, ItemSource.fromIdOrNull("QUEST"))
        assertEquals(ItemSource.SHIP, ItemSource.fromIdOrNull("Ship"))
    }

    @Test
    fun `ItemSource returns null for unknown id`() {
        // Для валидатора: опечатка видна как null, а не как молчаливый пропуск.
        assertNull(ItemSource.fromIdOrNull("shp"))
        assertNull(ItemSource.fromIdOrNull(""))
    }

    @Test
    fun `ItemSource fromId throws for unknown id`() {
        // Для Jackson: опечатка в контенте падает сразу при загрузке.
        var failed = false
        try {
            ItemSource.fromId("shp")
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed, "неизвестный id — исключение, а не null")
    }

    @Test
    fun `ItemSource serializes to its id`() {
        assertEquals("\"quest\"", mapper.writeValueAsString(ItemSource.QUEST))
    }

    // ── QuestInventory: базовые операции ────────────────────────────────

    @Test
    fun `count is zero for empty inventory`() {
        assertEquals(0, QuestInventory.count(emptyMap(), "laser"))
    }

    @Test
    fun `grant adds items`() {
        val stats = QuestInventory.grant(emptyMap(), "laser", 3)
        assertEquals(3, QuestInventory.count(stats, "laser"))
    }

    @Test
    fun `grant accumulates`() {
        var stats = QuestInventory.grant(emptyMap(), "laser", 3)
        stats = QuestInventory.grant(stats, "laser", 2)
        assertEquals(5, QuestInventory.count(stats, "laser"))
    }

    @Test
    fun `grant with non-positive count is a no-op`() {
        val stats = QuestInventory.grant(emptyMap(), "laser", 5)
        assertEquals(stats, QuestInventory.grant(stats, "laser", 0))
        assertEquals(stats, QuestInventory.grant(stats, "laser", -3))
    }

    @Test
    fun `take removes items`() {
        val stats = QuestInventory.grant(emptyMap(), "laser", 5)
        val (next, taken) = QuestInventory.take(stats, "laser", 2)
        assertEquals(2, taken)
        assertEquals(3, QuestInventory.count(next, "laser"))
    }

    @Test
    fun `take more than available takes only what is there`() {
        val stats = QuestInventory.grant(emptyMap(), "laser", 2)
        val (next, taken) = QuestInventory.take(stats, "laser", 10)

        // Модель выбрана осознанно: команда уже исполнена (шаг пройден),
        // откатить её нельзя — списываем сколько получится, в минус не уходим.
        assertEquals(2, taken, "забрано ровно столько, сколько было")
        assertEquals(0, QuestInventory.count(next, "laser"), "инвентарь не ушёл в минус")
    }

    @Test
    fun `take from empty inventory yields zero`() {
        val (next, taken) = QuestInventory.take(emptyMap(), "laser", 5)
        assertEquals(0, taken)
        assertEquals(0, QuestInventory.count(next, "laser"))
    }

    @Test
    fun `negative stored count is read as zero`() {
        // Контент мог записать отрицательное значение — читаем как 0,
        // чтобы «отрицательный инвентарь» не появился.
        val stats = mapOf(QuestInventory.itemKey("laser") to -5)
        assertEquals(0, QuestInventory.count(stats, "laser"))
    }

    @Test
    fun `items lists only non-empty entries sorted by id`() {
        var stats = QuestInventory.grant(emptyMap(), "zzz", 1)
        stats = QuestInventory.grant(stats, "aaa", 2)
        stats = QuestInventory.grant(stats, "mmm", 3)
        stats = QuestInventory.take(stats, "mmm", 3).first

        val items = QuestInventory.items(stats)
        assertEquals(listOf("aaa" to 2, "zzz" to 1), items, "порядок по itemId, пустые отброшены")
    }

    @Test
    fun `inventory keys do not clash with quest stats`() {
        // Статы квеста живут в той же мапе — префикс должен их разделять.
        val stats = mapOf("stability" to 40, "burnout" to 20)
        assertEquals(0, QuestInventory.count(stats, "stability"), "стат не считается предметом")
        assertTrue(QuestInventory.items(stats).isEmpty(), "items не видит статы")
    }

    // ── Идемпотентность ─────────────────────────────────────────────────

    @Test
    fun `applied command is not applied twice`() {
        val cmd = QuestCommand.GrantQuestItem("c1", "laser", 5)
        val (afterFirst, appliedFirst) = QuestPrimitivesFixture.apply(cmd, "s1", emptyMap())

        assertTrue(appliedFirst, "первый раз применяется")
        assertEquals(5, QuestInventory.count(afterFirst, "laser"))

        val (afterSecond, appliedSecond) = QuestPrimitivesFixture.apply(cmd, "s1", afterFirst)
        assertTrue(!appliedSecond, "повтор — no-op")
        assertEquals(5, QuestInventory.count(afterSecond, "laser"), "награда не удвоилась")
    }

    @Test
    fun `same command on different steps applies twice`() {
        val cmd = QuestCommand.GrantQuestItem("c1", "laser", 5)
        val (afterS1, _) = QuestPrimitivesFixture.apply(cmd, "s1", emptyMap())
        val (afterS2, applied) = QuestPrimitivesFixture.apply(cmd, "s2", afterS1)

        assertTrue(applied, "другой шаг — другое применение")
        assertEquals(10, QuestInventory.count(afterS2, "laser"))
    }

    @Test
    fun `different commands on the same step both apply`() {
        val c1 = QuestCommand.GrantQuestItem("c1", "laser", 1)
        val c2 = QuestCommand.GrantQuestItem("c2", "missile", 2)
        val (after1, _) = QuestPrimitivesFixture.apply(c1, "s1", emptyMap())
        val (after2, applied) = QuestPrimitivesFixture.apply(c2, "s1", after1)

        assertTrue(applied)
        assertEquals(1, QuestInventory.count(after2, "laser"))
        assertEquals(2, QuestInventory.count(after2, "missile"))
    }

    @Test
    fun `take command is idempotent`() {
        val stats = QuestInventory.grant(emptyMap(), "laser", 10)
        val cmd = QuestCommand.TakeQuestItem("t1", "laser", 3)

        val (afterFirst, appliedFirst) = QuestPrimitivesFixture.apply(cmd, "s1", stats)
        val (afterSecond, appliedSecond) = QuestPrimitivesFixture.apply(cmd, "s1", afterFirst)

        assertTrue(appliedFirst)
        assertTrue(!appliedSecond)
        assertEquals(7, QuestInventory.count(afterSecond, "laser"), "списано один раз")
    }

    // ── Обратная совместимость JSON ─────────────────────────────────────

    @Test
    fun `old Activity without inventorySources reads as empty`() {
        val json = """
            {
              "id": "legacy_activity",
              "kind": "WORK",
              "title": "Legacy",
              "source": "STATION",
              "steps": [
                { "id": "s1", "condition": { "type": "WAIT", "ticks": 10 } }
              ]
            }
        """.trimIndent()

        val activity = mapper.readValue(json, Activity::class.java)
        assertTrue(
            activity.inventorySources.isEmpty(),
            "старый JSON без поля читается, поле = emptyList (обратная совместимость)",
        )
    }

    @Test
    fun `Activity with inventorySources reads the list`() {
        val json = """
            {
              "id": "item_activity",
              "kind": "WORK",
              "title": "Item quest",
              "source": "STATION",
              "inventorySources": ["quest", "ship"],
              "steps": [
                { "id": "s1", "condition": { "type": "WAIT", "ticks": 10 } }
              ]
            }
        """.trimIndent()

        val activity = mapper.readValue(json, Activity::class.java)
        assertEquals(listOf(ItemSource.QUEST, ItemSource.SHIP), activity.inventorySources)
    }

    @Test
    fun `unknown inventory source throws at load time`() {
        val json = """
            {
              "id": "bad_activity",
              "kind": "WORK",
              "title": "Bad",
              "source": "STATION",
              "inventorySources": ["shp"],
              "steps": [
                { "id": "s1", "condition": { "type": "WAIT", "ticks": 10 } }
              ]
            }
        """.trimIndent()

        // Опечатка должна падать при загрузке контента, а не тихо отключать источник.
        var failed = false
        try {
            mapper.readValue(json, Activity::class.java)
        } catch (e: Exception) {
            failed = true
        }
        assertTrue(failed, "неизвестный источник — ошибка чтения контента")
    }

    // ── Детерминизм ─────────────────────────────────────────────────────

    @Test
    fun `two runs produce identical results`() {
        fun run(): Map<String, Int> {
            var stats: Map<String, Int> = emptyMap()
            stats = QuestPrimitivesFixture.apply(
                QuestCommand.GrantQuestItem("c1", "laser", 3), "s1", stats,
            ).first
            stats = QuestPrimitivesFixture.apply(
                QuestCommand.GrantQuestItem("c2", "missile", 1), "s1", stats,
            ).first
            stats = QuestPrimitivesFixture.apply(
                QuestCommand.TakeQuestItem("c3", "laser", 1), "s2", stats,
            ).first
            return stats
        }

        assertEquals(run(), run(), "одинаковый вход — одинаковая мапа")
    }
}

/**
 * Фасад над логикой идемпотентности для тестов модели.
 *
 * ## Почему дубль, а не вызов настоящего кода
 *
 * `QuestPrimitives.applyCommand` живёт в `:activity-engine`, а этот тест —
 * в `:activity-model`. Обратная зависимость создала бы цикл модулей
 * (`:activity-engine` уже зависит от `:activity-model`).
 *
 * Соответствие фасада настоящей реализации проверяется отдельно
 * в `:activity-engine` — `QuestPrimitivesTest`. Здесь тестируется
 * **модель** ([QuestInventory]): ключи, границы, отсутствие минуса.
 */
internal object QuestPrimitivesFixture {
    fun apply(
        command: QuestCommand,
        stepId: String,
        questStats: Map<String, Int>,
    ): Pair<Map<String, Int>, Boolean> {
        if (QuestInventory.isApplied(questStats, stepId, command.commandId)) {
            return questStats to false
        }
        val updated = when (command) {
            is QuestCommand.GrantQuestItem ->
                QuestInventory.grant(questStats, command.itemId, command.count)
            is QuestCommand.TakeQuestItem ->
                QuestInventory.take(questStats, command.itemId, command.count).first
        }
        return QuestInventory.markApplied(updated, stepId, command.commandId) to true
    }
}
