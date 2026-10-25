package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.WitnessRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Модель штрафа за убийство (2026-10-26).
 *
 * Раньше было «-25 каждому свидетелю»: десять свидетелей давали -250,
 * то есть неограниченный штраф за одно убийство. Теперь база -10 на фракцию
 * и -5 сверху за свидетеля.
 */
class ShipKilledRuleTest {

    private val rule = ShipKilledRule()

    private fun event(shooter: String = "player", target: String = "pirate-1") =
        ShipKilledEvent(
            eventId = "e1",
            timestampMs = 0L,
            shooterId = shooter,
            targetId = target,
            targetFaction = "pirates",
            systemId = "sol",
        )

    private fun ctx(
        shooterFaction: String? = "player",
        victimFaction: String? = "pirates",
        witnesses: List<WitnessRef> = emptyList(),
    ) = ReputationContext(
        currentReputation = emptyMap(),
        currentTick = 100L,
        playerId = "player",
        shooterFaction = shooterFaction,
        targetFaction = victimFaction,
        witnesses = witnesses,
    )

    @Test
    fun `applies only to ship killed events`() {
        assertTrue(rule.appliesTo(event()))
    }

    @Test
    fun `kill without witnesses gives minus ten to victim faction`() {
        val delta = rule.computeDelta(event(), ctx())
        assertEquals(-10, delta.changes["pirates"])
    }

    @Test
    fun `kill with witness adds minus five`() {
        val delta = rule.computeDelta(
            event(),
            ctx(witnesses = listOf(WitnessRef("pirate-2", "pirates"))),
        )
        assertEquals(-15, delta.changes["pirates"])
    }

    @Test
    fun `multiple witnesses do not multiply the penalty`() {
        // Раньше каждый свидетель давал -25. Теперь штраф ограничен.
        val delta = rule.computeDelta(
            event(),
            ctx(witnesses = List(10) { WitnessRef("pirate-$it", "pirates") }),
        )
        assertEquals(-15, delta.changes["pirates"])
    }

    @Test
    fun `witness of another faction does not strengthen the penalty`() {
        val delta = rule.computeDelta(
            event(),
            ctx(witnesses = listOf(WitnessRef("trader-1", "traders"))),
        )
        assertEquals(-10, delta.changes["pirates"])
    }

    @Test
    fun `penalty applies to the victim faction, not the witness`() {
        val delta = rule.computeDelta(
            event(),
            ctx(witnesses = listOf(WitnessRef("pirate-2", "pirates"))),
        )
        assertEquals(setOf("pirates"), delta.changes.keys)
    }

    @Test
    fun `self kill gives no penalty`() {
        val delta = rule.computeDelta(event(shooter = "pirate-1"), ctx())
        assertTrue(delta.isEmpty())
    }

    @Test
    fun `same faction kill is not punished here`() {
        // Внутрифракционная резня — это BetrayalEvent, отдельное правило.
        val delta = rule.computeDelta(
            event(),
            ctx(shooterFaction = "pirates", victimFaction = "pirates"),
        )
        assertTrue(delta.isEmpty())
    }

    @Test
    fun `unknown factions produce no penalty`() {
        assertTrue(rule.computeDelta(event(), ctx(shooterFaction = null)).isEmpty())
        assertTrue(rule.computeDelta(event(), ctx(victimFaction = null)).isEmpty())
    }

    @Test
    fun `ten kills reach the hostility threshold`() {
        // Ключевая проверка баланса: десять убийств = -100 = вражда.
        val total = (1..10).sumOf { rule.computeDelta(event(), ctx()).changes["pirates"]!! }
        assertEquals(-100, total)
    }

    @Test
    fun `single kill does not make the faction hostile`() {
        val penalty = rule.computeDelta(event(), ctx()).changes["pirates"]!!
        assertTrue(penalty > -100)
    }

    @Test
    fun `rule is deterministic`() {
        val first = rule.computeDelta(event(), ctx(witnesses = listOf(WitnessRef("p", "pirates"))))
        val second = rule.computeDelta(event(), ctx(witnesses = listOf(WitnessRef("p", "pirates"))))
        assertEquals(first, second)
    }
}
