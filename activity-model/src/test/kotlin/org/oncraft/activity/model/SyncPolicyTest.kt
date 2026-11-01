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
 * ACTIVITY Фаза 4b: политика барьера — **данные**, а не код.
 *
 * Три режима соответствуют трём реальным сценариям:
 *  - `WAIT_ALL` — «все собрались у сейфа»;
 *  - `WAIT_WITH_TIMEOUT` — «облава через три хода»;
 *  - `WAIT_WITH_KICK` — «турнир, опоздавших не ждут».
 */
class SyncPolicyTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private fun syncStep(policy: SyncPolicy) = Step(
        id = "safe",
        condition = Condition(type = ConditionType.CHOICE),
        sync = true,
        syncPolicy = policy,
    )

    // ── 1. Дефолт и соло-паритет ─────────────────────────────────────────

    @Test
    fun `step without policy waits forever`() {
        val step = Step(id = "s", condition = Condition(type = ConditionType.CHOICE), sync = true)

        assertEquals(SyncMode.WAIT_ALL, step.syncPolicy.mode)
        assertTrue(step.syncPolicy.isUnbounded)
    }

    @Test
    fun `solo is always satisfied regardless of policy`() {
        // Главное свойство: соло не должно меняться ни при какой политике.
        listOf(
            SyncPolicy(SyncMode.WAIT_ALL),
            SyncPolicy(SyncMode.WAIT_WITH_TIMEOUT, timeoutTicks = 3),
            SyncPolicy(SyncMode.WAIT_WITH_KICK, kickIdleTicks = 2),
        ).forEach { policy ->
            val step = syncStep(policy)
            assertTrue(step.syncSatisfied(arrived = 0, accepted = 1), "Соло при $policy")
        }
    }

    @Test
    fun `non-sync step is always satisfied`() {
        val step = Step(
            id = "s",
            condition = Condition(type = ConditionType.CHOICE),
            sync = false,
            syncPolicy = SyncPolicy(SyncMode.WAIT_ALL),
        )

        assertTrue(step.syncSatisfied(arrived = 0, accepted = 5))
    }

    // ── 2. WAIT_ALL ──────────────────────────────────────────────────────

    @Test
    fun `wait all blocks until everyone arrives`() {
        val step = syncStep(SyncPolicy(SyncMode.WAIT_ALL))

        assertFalse(step.syncSatisfied(arrived = 1, accepted = 3))
        assertTrue(step.syncSatisfied(arrived = 3, accepted = 3))
    }

    @Test
    fun `wait all with a timeout behaves like a timeout`() {
        // Смысл режима с цифрой: «ждём до N, потом идём без них».
        val step = syncStep(SyncPolicy(SyncMode.WAIT_ALL, timeoutTicks = 5))

        assertFalse(step.syncSatisfied(arrived = 1, accepted = 3, elapsedTicks = 4))
        assertTrue(step.syncSatisfied(arrived = 1, accepted = 3, elapsedTicks = 5))
    }

    // ── 3. WAIT_WITH_TIMEOUT ─────────────────────────────────────────────

    @Test
    fun `timeout proceeds without the latecomer`() {
        val step = syncStep(SyncPolicy(SyncMode.WAIT_WITH_TIMEOUT, timeoutTicks = 10))

        assertFalse(step.syncSatisfied(arrived = 1, accepted = 2, elapsedTicks = 9))
        assertTrue(step.syncSatisfied(arrived = 1, accepted = 2, elapsedTicks = 10))
    }

    @Test
    fun `full party passes before the timeout`() {
        val step = syncStep(SyncPolicy(SyncMode.WAIT_WITH_TIMEOUT, timeoutTicks = 100))

        assertTrue(step.syncSatisfied(arrived = 2, accepted = 2, elapsedTicks = 0))
    }

    @Test
    fun `remaining ticks never goes negative`() {
        val policy = SyncPolicy(SyncMode.WAIT_WITH_TIMEOUT, timeoutTicks = 5)

        assertEquals(5, policy.remainingTicks(0))
        assertEquals(0, policy.remainingTicks(5))
        assertEquals(0, policy.remainingTicks(99), "Истёкший таймаут — ноль, а не минус")
    }

    @Test
    fun `unbounded policy has no remaining ticks`() {
        assertNull(SyncPolicy.WAIT_ALL_FOREVER.remainingTicks(1000))
    }

    // ── 4. WAIT_WITH_KICK ────────────────────────────────────────────────

    @Test
    fun `kick recalculates the barrier`() {
        // Двое дошли, третьего выкинули — барьер пройден.
        val step = syncStep(SyncPolicy(SyncMode.WAIT_WITH_KICK, kickIdleTicks = 3))

        assertFalse(
            step.syncSatisfied(arrived = 2, accepted = 3, idlePlayerIds = emptySet()),
            "Без киков ждём всех",
        )
        assertTrue(
            step.syncSatisfied(arrived = 2, accepted = 3, idlePlayerIds = setOf("bob")),
            "Выкинутый перестаёт считаться",
        )
    }

    @Test
    fun `should kick only after the idle threshold`() {
        val policy = SyncPolicy(SyncMode.WAIT_WITH_KICK, kickIdleTicks = 5)

        assertFalse(policy.shouldKick(4))
        assertTrue(policy.shouldKick(5))
        assertTrue(policy.shouldKick(99))
    }

    @Test
    fun `kick without a threshold never kicks`() {
        val policy = SyncPolicy(SyncMode.WAIT_WITH_KICK, kickIdleTicks = 0)
        assertFalse(policy.shouldKick(1000))
    }

    @Test
    fun `kick mode does not kick in other modes`() {
        assertFalse(SyncPolicy(SyncMode.WAIT_ALL, kickIdleTicks = 1).shouldKick(100))
        assertFalse(SyncPolicy(SyncMode.WAIT_WITH_TIMEOUT, kickIdleTicks = 1).shouldKick(100))
    }

    // ── 5. Совместимость и сейв ──────────────────────────────────────────

    @Test
    fun `old json without syncPolicy parses as wait forever`() {
        val json = """{"id":"s","condition":{"type":"CHOICE"},"sync":true}"""
        val step = mapper.readValue(json, Step::class.java)

        assertEquals(SyncMode.WAIT_ALL, step.syncPolicy.mode)
        assertTrue(step.syncPolicy.isUnbounded)
    }

    @Test
    fun `policy survives json round-trip`() {
        val original = SyncPolicy(SyncMode.WAIT_WITH_KICK, timeoutTicks = 7, kickIdleTicks = 3)
        val json = mapper.writeValueAsString(original)
        val back = mapper.readValue(json, SyncPolicy::class.java)

        assertEquals(original, back)
    }

    @Test
    fun `negative numbers are rejected`() {
        assertTrue(runCatching { SyncPolicy(SyncMode.WAIT_ALL, timeoutTicks = -1) }.isFailure)
        assertTrue(runCatching { SyncPolicy(SyncMode.WAIT_ALL, kickIdleTicks = -1) }.isFailure)
    }
}
