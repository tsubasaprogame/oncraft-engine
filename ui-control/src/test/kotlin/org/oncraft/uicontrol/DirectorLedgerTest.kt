package org.oncraft.uicontrol

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DirectorLedgerTest {

    private val director = Principal("server:director", UiRole.DIRECTOR)

    private fun DirectorLedger.credits(
        commandId: String,
        tick: Long,
        amount: Int = 100,
        principal: Principal = director,
    ): EffectDecision = submit(
        principal = principal,
        commandId = commandId,
        wireId = "grant_credits",
        params = mapOf("amount" to amount.toString()),
        tick = tick,
    )

    @Test
    fun `duplicate command applies once and replays the recorded effect`() {
        val ledger = DirectorLedger()

        val first = assertIs<EffectDecision.Apply>(ledger.credits("cmd-1", tick = 1))
        val second = assertIs<EffectDecision.Replayed>(ledger.credits("cmd-1", tick = 2))

        assertEquals(Effect.GrantCredits(100), first.effect)
        assertEquals(first.effect, second.effect)
        assertEquals(first.auditSequence, second.appliedSequence)
        assertEquals(1, ledger.appliedCount())
        assertEquals(
            listOf(AuditOutcome.Applied, AuditOutcome.Replayed),
            ledger.audit().map(AuditEntry::outcome),
        )
    }

    @Test
    fun `same command id from another principal is a different command`() {
        val ledger = DirectorLedger()
        val otherDirector = Principal("server:director-2", UiRole.DIRECTOR)

        assertIs<EffectDecision.Apply>(ledger.credits("cmd-1", tick = 1))
        assertIs<EffectDecision.Apply>(
            ledger.credits("cmd-1", tick = 1, principal = otherDirector),
        )

        assertEquals(2, ledger.appliedCount())
        assertEquals(
            listOf("server:director", "server:director-2"),
            ledger.audit().filter { it.outcome == AuditOutcome.Applied }.map(AuditEntry::principalId),
        )
    }

    @Test
    fun `per tick budget blocks the extra effect without partial writes`() {
        val ledger = DirectorLedger(budget = EffectBudget(perTick = 2, perSession = 10))

        assertIs<EffectDecision.Apply>(ledger.credits("cmd-1", tick = 7))
        assertIs<EffectDecision.Apply>(ledger.credits("cmd-2", tick = 7))
        val rejected = assertIs<EffectDecision.Reject>(ledger.credits("cmd-3", tick = 7))

        assertEquals(UiControlError.BudgetExceeded, rejected.error)
        assertEquals(2, ledger.appliedCount())
        assertEquals(2, ledger.retainedCommands())
        assertEquals(AuditOutcome.Rejected, ledger.audit().last().outcome)
        assertEquals(UiControlError.BudgetExceeded, ledger.audit().last().error)
    }

    @Test
    fun `per tick budget resets on the next tick while session budget persists`() {
        val ledger = DirectorLedger(budget = EffectBudget(perTick = 1, perSession = 2))

        assertIs<EffectDecision.Apply>(ledger.credits("cmd-1", tick = 1))
        assertIs<EffectDecision.Reject>(ledger.credits("cmd-2", tick = 1))
        assertIs<EffectDecision.Apply>(ledger.credits("cmd-2", tick = 2))
        val exhausted = assertIs<EffectDecision.Reject>(ledger.credits("cmd-3", tick = 3))

        assertEquals(UiControlError.BudgetExceeded, exhausted.error)
        assertEquals(2, ledger.appliedCount())
    }

    @Test
    fun `rejected commands do not consume budget or idempotency slots`() {
        val ledger = DirectorLedger(budget = EffectBudget(perTick = 1, perSession = 1))

        assertEquals(
            UiControlError.UnknownEffect,
            assertIs<EffectDecision.Reject>(ledger.submit(director, "cmd-bad", "reboot_world", emptyMap(), 1)).error,
        )
        assertEquals(
            UiControlError.NotPermitted,
            assertIs<EffectDecision.Reject>(
                ledger.credits("cmd-denied", tick = 1, principal = Principal("p:1", UiRole.PLAYER)),
            ).error,
        )
        assertEquals(0, ledger.retainedCommands())

        assertIs<EffectDecision.Apply>(ledger.credits("cmd-ok", tick = 1))
        assertEquals(1, ledger.appliedCount())
    }

    @Test
    fun `stale ticks are rejected and do not move the clock backwards`() {
        val ledger = DirectorLedger()
        assertIs<EffectDecision.Apply>(ledger.credits("cmd-2", tick = 2))

        val stale = assertIs<EffectDecision.Reject>(ledger.credits("cmd-1", tick = 1))
        assertEquals(UiControlError.StaleTick, stale.error)

        // The clock is still at 2: another command at tick 1 is stale as well.
        assertEquals(
            UiControlError.StaleTick,
            assertIs<EffectDecision.Reject>(ledger.credits("cmd-3", tick = 1)).error,
        )
        assertEquals(1, ledger.appliedCount())
    }

    @Test
    fun `malformed command ids and negative ticks are rejected with stable codes`() {
        val ledger = DirectorLedger()

        assertEquals(
            UiControlError.BadParams,
            assertIs<EffectDecision.Reject>(ledger.credits("   ", tick = 1)).error,
        )
        assertEquals(
            UiControlError.BadParams,
            assertIs<EffectDecision.Reject>(
                ledger.credits("c".repeat(DirectorLedger.MAX_COMMAND_ID_CHARS + 1), tick = 1),
            ).error,
        )
        assertEquals(
            UiControlError.BadParams,
            assertIs<EffectDecision.Reject>(ledger.credits("cmd-1", tick = -1)).error,
        )
        assertEquals(0, ledger.appliedCount())
    }

    @Test
    fun `audit is append only, ordered and immutable through the snapshot`() {
        val ledger = DirectorLedger()
        ledger.credits("cmd-1", tick = 1)
        ledger.submit(director, "cmd-2", "hack_world", emptyMap(), 1)
        ledger.credits("cmd-1", tick = 2)

        val snapshot = ledger.audit()
        assertEquals(3, snapshot.size)
        assertEquals(listOf(1L, 2L, 3L), snapshot.map(AuditEntry::sequence))
        assertEquals(
            listOf(AuditOutcome.Applied, AuditOutcome.Rejected, AuditOutcome.Replayed),
            snapshot.map(AuditEntry::outcome),
        )

        ledger.credits("cmd-3", tick = 3)
        assertEquals(3, snapshot.size, "snapshot must not grow after the fact")
        assertEquals(4, ledger.audit().size)
        assertTrue(ledger.audit().zipWithNext().all { (a, b) -> b.sequence == a.sequence + 1 })
    }

    @Test
    fun `audit records the tick, principal, role and effect of every decision`() {
        val ledger = DirectorLedger()
        ledger.credits("cmd-1", tick = 42)

        val entry = ledger.audit().single()
        assertEquals(42, entry.tick)
        assertEquals("server:director", entry.principalId)
        assertEquals(UiRole.DIRECTOR, entry.role)
        assertEquals("cmd-1", entry.commandId)
        assertEquals("grant_credits", entry.wireId)
        assertEquals(null, entry.error)
    }

    @Test
    fun `bounded idempotency store evicts the oldest command first`() {
        val ledger = DirectorLedger(idempotencyCapacity = 2)
        ledger.credits("cmd-1", tick = 1)
        ledger.credits("cmd-2", tick = 1)
        assertEquals(2, ledger.retainedCommands())

        ledger.credits("cmd-3", tick = 1)
        assertEquals(2, ledger.retainedCommands())
        assertIs<EffectDecision.Replayed>(ledger.credits("cmd-3", tick = 1))

        // cmd-1 fell out of the window; per-session budget is the remaining guard.
        assertIs<EffectDecision.Apply>(ledger.credits("cmd-1", tick = 1))
    }

    @Test
    fun `tester broadcast is authorized while a player effect is not`() {
        val ledger = DirectorLedger()
        val tester = Principal("agent:tester", UiRole.TESTER)

        assertIs<EffectDecision.Apply>(
            ledger.submit(tester, "cmd-b", "broadcast_message", mapOf("text" to "hi"), 1),
        )
        assertEquals(
            UiControlError.NotPermitted,
            assertIs<EffectDecision.Reject>(
                ledger.submit(tester, "cmd-c", "grant_credits", mapOf("amount" to "5"), 1),
            ).error,
        )
    }
}
