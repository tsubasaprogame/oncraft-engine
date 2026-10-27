package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5, пункт 6: история попыток поверх `Activity.repeatable`.
 *
 * `repeatable` разрешает повтор, но ничего не помнит. Журнал даёт три вещи,
 * которых без него не получить:
 *  - `attemptNumber` — «на втором заходе преступник другой»;
 *  - `closedAtTick` — cooldown («вернись через 3 дня»);
 *  - сам факт «проходили или нет».
 */
class AttemptLogTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    // ── 1. Нумерация и подсчёт ───────────────────────────────────────────

    @Test
    fun `empty log reports zero attempts and first number is 1`() {
        val log = AttemptLog()
        assertEquals(0, log.countFor("q"))
        assertEquals(1, log.nextAttemptNumber("q"))
        assertNull(log.lastFor("q"))
        assertTrue(log.isEmpty)
    }

    @Test
    fun `attempts accumulate and next number grows`() {
        var log = AttemptLog()
        log = log.withAttempt(ActivityAttempt("q", attemptNumber = log.nextAttemptNumber("q"), closedAtTick = 10L))
        assertEquals(1, log.countFor("q"))
        assertEquals(2, log.nextAttemptNumber("q"))

        log = log.withAttempt(ActivityAttempt("q", attemptNumber = log.nextAttemptNumber("q"), closedAtTick = 20L))
        assertEquals(2, log.countFor("q"))
        assertEquals(3, log.nextAttemptNumber("q"))
        assertEquals(20L, log.lastFor("q")?.closedAtTick)
    }

    @Test
    fun `attempts are tracked per activity`() {
        var log = AttemptLog()
        log = log.withAttempt(ActivityAttempt("a", 1, 10L))
        log = log.withAttempt(ActivityAttempt("b", 1, 10L))
        log = log.withAttempt(ActivityAttempt("a", 2, 20L))

        assertEquals(2, log.countFor("a"))
        assertEquals(1, log.countFor("b"))
        // Следующая попытка — та, которой ещё не было: у "a" их 2 → будет 3.
        assertEquals(3, log.nextAttemptNumber("a"))
        assertEquals(2, log.nextAttemptNumber("b"))
    }

    @Test
    fun `invalid attempt is rejected`() {
        val tooSmall = runCatching { ActivityAttempt("q", attemptNumber = 0) }
        assertTrue(tooSmall.isFailure, "attemptNumber начинается с 1")

        val blank = runCatching { ActivityAttempt("  ") }
        assertTrue(blank.isFailure, "Пустой activityId недопустим")
    }

    // ── 2. Cooldown ──────────────────────────────────────────────────────

    @Test
    fun `cooldown is open when there were no attempts`() {
        assertTrue(AttemptLog().isCooldownOver("q", nowTick = 0L, cooldownDays = 3, ticksPerDay = 500L))
    }

    @Test
    fun `zero cooldown allows immediate retry`() {
        val log = AttemptLog().withAttempt(ActivityAttempt("q", 1, closedAtTick = 100L))
        assertTrue(log.isCooldownOver("q", nowTick = 100L, cooldownDays = 0, ticksPerDay = 500L))
    }

    @Test
    fun `cooldown blocks until the required days pass`() {
        val log = AttemptLog().withAttempt(ActivityAttempt("q", 1, closedAtTick = 1000L))
        val day = 500L

        assertFalse(
            log.isCooldownOver("q", nowTick = 1499L, cooldownDays = 1, ticksPerDay = day),
            "Меньше суток — ещё нельзя",
        )
        assertTrue(
            log.isCooldownOver("q", nowTick = 1500L, cooldownDays = 1, ticksPerDay = day),
            "Ровно сутки — можно",
        )
    }

    @Test
    fun `three day cooldown needs three full days`() {
        val log = AttemptLog().withAttempt(ActivityAttempt("q", 1, closedAtTick = 0L))
        val day = 500L
        assertFalse(log.isCooldownOver("q", 1499L, 3, day))
        assertTrue(log.isCooldownOver("q", 1500L, 3, day))
    }

    @Test
    fun `clock rollback keeps the cooldown closed`() {
        // Сейв из будущего или откат часов: лучше заблокировать, чем открыть раньше времени.
        val log = AttemptLog().withAttempt(ActivityAttempt("q", 1, closedAtTick = 10_000L))
        assertFalse(
            log.isCooldownOver("q", nowTick = 0L, cooldownDays = 1, ticksPerDay = 500L),
            "Отрицательная разница не должна открывать повтор",
        )
    }

    @Test
    fun `zero ticksPerDay does not divide by zero`() {
        val log = AttemptLog().withAttempt(ActivityAttempt("q", 1, closedAtTick = 0L))
        assertFalse(
            log.isCooldownOver("q", nowTick = 10_000L, cooldownDays = 1, ticksPerDay = 0L),
            "Некорректная длина дня — блокируем, а не падаем",
        )
    }

    // ── 3. Совместимость и сериализация ──────────────────────────────────

    @Test
    fun `old player save without attempts reads as empty`() {
        // Проверка совместимости живёт в :player-model — здесь нет зависимости на неё.
        // См. PlayerStateAttemptTest.
        val log = mapper.readValue("{}", AttemptLog::class.java)
        assertTrue(log.isEmpty)
        assertEquals(1, log.nextAttemptNumber("q"))
    }

    @Test
    fun `attempt log survives json round-trip`() {
        val original = AttemptLog()
            .withAttempt(ActivityAttempt("q", 1, closedAtTick = 100L, finaleId = "finale_a"))
            .withAttempt(ActivityAttempt("q", 2, closedAtTick = 200L, finaleId = "finale_b"))

        val json = mapper.writeValueAsString(original)
        val back = mapper.readValue(json, AttemptLog::class.java)

        assertEquals(2, back.countFor("q"))
        assertEquals("finale_b", back.lastFor("q")?.finaleId)
        assertEquals(original, back)
    }
}
