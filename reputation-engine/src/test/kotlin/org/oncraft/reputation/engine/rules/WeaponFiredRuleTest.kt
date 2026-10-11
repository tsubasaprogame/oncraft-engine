package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.BetrayalEvent
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.event.model.TradeCompletedEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.oncraft.reputation.engine.rules.BetrayalRule
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.WitnessRef
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/**
 * TD-80/3e-1: тесты для WeaponFiredRule и ProjectileHitRule.
 *
 * MVP правила:
 * - WeaponFiredRule → delta = 0 (не влияет на factionOpinions).
 *   Оставлен для других систем (activity, debug).
 * - ProjectileHitRule → witness faction -= 2 (единственный reputation delta от выстрела).
 *
 * Общие правила:
 * - witnesses той же фракции, что target → получают delta.
 * - witness той же фракции, что attacker → НЕ получают delta.
 * - attacker НЕ получает delta в own factionOpinions.
 * - target НЕ получает delta в own factionOpinions.
 * - event с пустыми witnesses → no change.
 * - cross-faction skip: attacker.faction == target.faction → no change.
 */
class WeaponFiredRuleTest {

    private val rule = WeaponFiredRule(
        personalDelta = -5,
        witnessFactionDelta = 0  // MVP: no factionOpinions delta
    )

    private val merchantFaction = "merchants"
    private val pirateFaction = "pirates"

    // --- appliesTo ---

    @kotlin.test.Test
    fun `appliesTo returns true for WeaponFiredEvent`() {
        val event = WeaponFiredEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", weaponId = "laser",
            targetId = "target1", slotIndex = 0, systemId = "sol"
        )
        assertTrue(rule.appliesTo(event))
    }

    @kotlin.test.Test
    fun `appliesTo returns false for non-WeaponFiredEvent`() {
        val event = ProjectileHitEvent(
            eventId = "e2", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        assertFalse(rule.appliesTo(event))
    }

    // --- MVP: WeaponFiredRule produces no factionOpinions delta ---

    @kotlin.test.Test
    fun `MVP: weapon fired produces no factionOpinions delta`() {
        // В MVP WeaponFiredRule не влияет на reputation.
        // Только ProjectileHitRule (-2) применяет delta.
        val event = WeaponFiredEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", weaponId = "laser",
            targetId = "target1", slotIndex = 0, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", merchantFaction)
            )
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `MVP: weapon fired with witnesses → no factionOpinions change`() {
        val event = WeaponFiredEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", weaponId = "laser",
            targetId = "target1", slotIndex = 0, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(WitnessRef("w1", merchantFaction))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }
}

class ProjectileHitRuleTest {

    private val rule = ProjectileHitRule(
        personalDelta = -10,
        witnessFactionDelta = -2
    )

    private val merchantFaction = "merchants"
    private val pirateFaction = "pirates"

    @kotlin.test.Test
    fun `appliesTo returns true for ProjectileHitEvent`() {
        val event = ProjectileHitEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        assertTrue(rule.appliesTo(event))
    }

    @kotlin.test.Test
    fun `appliesTo returns false for non-ProjectileHitEvent`() {
        val event = WeaponFiredEvent(
            eventId = "e2", timestampMs = 1000L,
            shooterId = "shooter1", weaponId = "laser",
            targetId = "target1", slotIndex = 0, systemId = "sol"
        )
        assertFalse(rule.appliesTo(event))
    }

    @kotlin.test.Test
    fun `witness of target faction receives delta`() {
        // Пират попал в торговца → пираты-merchants получают -2.
        val event = ProjectileHitEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", pirateFaction)
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(1, delta.changes.size)
        assertEquals(-2, delta.changes["w1"])
        assertFalse(delta.changes.containsKey("w2"))
        assertEquals("projectile_hit_witness", delta.reason)
    }

    @kotlin.test.Test
    fun `cross-faction skip: attacker.faction == target.faction → no delta`() {
        val event = ProjectileHitEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(WitnessRef("w1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `empty witnesses → no delta`() {
        val event = ProjectileHitEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = emptyList()
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `single shot produces -2 total (not -3)`() {
        // WeaponFiredRule → 0 (MVP)
        // ProjectileHitRule → -2
        // Итого за один выстрел: -2 (не -3)
        val firedEvent = WeaponFiredEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", weaponId = "laser",
            targetId = "target1", slotIndex = 0, systemId = "sol"
        )
        val hitEvent = ProjectileHitEvent(
            eventId = "e2", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(WitnessRef("w1", merchantFaction))
        )

        val firedDelta = WeaponFiredRule().computeDelta(firedEvent, context)
        val hitDelta = rule.computeDelta(hitEvent, context)

        // WeaponFiredRule → EMPTY (MVP)
        assertTrue(firedDelta.isEmpty())
        // ProjectileHitRule → -2
        assertEquals(-2, hitDelta.changes["w1"])
    }

    @kotlin.test.Test
    fun `multiple witnesses of target faction → all receive delta`() {
        val event = ProjectileHitEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", merchantFaction),
                WitnessRef("w3", merchantFaction),
                WitnessRef("w4", pirateFaction) // skip
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(3, delta.changes.size)
        delta.changes.forEach { (actorId, value) ->
            if (actorId != "w4") {
                assertEquals(-2, value)
            }
        }
    }
}

class ShipKilledRuleTest {

    private val rule = ShipKilledRule()

    private val merchantFaction = "merchants"
    private val pirateFaction = "pirates"

    // --- appliesTo ---

    @kotlin.test.Test
    fun `appliesTo returns true for ShipKilledEvent`() {
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            targetFaction = merchantFaction, systemId = "sol"
        )
        assertTrue(rule.appliesTo(event))
    }

    @kotlin.test.Test
    fun `appliesTo returns false for non-ShipKilledEvent`() {
        val event = ProjectileHitEvent(
            eventId = "e2", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        assertFalse(rule.appliesTo(event))
    }

    // --- ShipKilledRule produces -25 for victim-faction witnesses ---

    @kotlin.test.Test
    fun `witness of victim faction receives -25 delta`() {
        // Пират убил торговца → пираты-merchants получают -25 о пиратах.
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "pirate1", targetId = "merchant1",
            targetFaction = merchantFaction, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", pirateFaction)
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(1, delta.changes.size)
        assertEquals(-25, delta.changes["w1"])
        assertFalse(delta.changes.containsKey("w2"))
        assertEquals("ship_killed_witness", delta.reason)
    }

    @kotlin.test.Test
    fun `attacker not updated in own factionOpinions`() {
        // Attacker НЕ получает delta в own factionOpinions.
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "pirate1", targetId = "merchant1",
            targetFaction = merchantFaction, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(WitnessRef("pirate1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        // Attacker (pirate1) — witness той же фракции, что shooter → skip.
        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `self-kill (attackerId == victimId) → no delta`() {
        // shooterId == targetId → самоубийство → skip.
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "ship1", targetId = "ship1",
            targetFaction = pirateFaction, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(WitnessRef("w1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `same-faction kill → no delta`() {
        // Пират убил пирата → внутрифракционная резня → skip.
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "pirate1", targetId = "pirate2",
            targetFaction = pirateFaction, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(WitnessRef("w1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `empty witnesses → no delta`() {
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "pirate1", targetId = "merchant1",
            targetFaction = merchantFaction, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = emptyList()
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `multiple victim-faction witnesses → all receive -25`() {
        val event = ShipKilledEvent(
            eventId = "e1", timestampMs = 1000L,
            shooterId = "pirate1", targetId = "merchant1",
            targetFaction = merchantFaction, systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", merchantFaction),
                WitnessRef("w3", merchantFaction),
                WitnessRef("w4", pirateFaction) // skip
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(3, delta.changes.size)
        delta.changes.forEach { (actorId, value) ->
            if (actorId != "w4") {
                assertEquals(-25, value)
            }
        }
    }
}

class TradeRuleTest {

    private val rule = TradeRule()

    private val merchantFaction = "merchants"
    private val pirateFaction = "pirates"

    // --- appliesTo ---

    @kotlin.test.Test
    fun `appliesTo returns true for TradeCompletedEvent`() {
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = merchantFaction,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        assertTrue(rule.appliesTo(event))
    }

    @kotlin.test.Test
    fun `appliesTo returns false for non-TradeCompletedEvent`() {
        val event = ProjectileHitEvent(
            eventId = "e2", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        assertFalse(rule.appliesTo(event))
    }

    // --- TradeRule produces +1 for market-faction witnesses ---

    @kotlin.test.Test
    fun `witness of market faction receives +1 delta about player`() {
        // Игрок торгует с merchants → merchants-свидетели получают +1 о player.
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = merchantFaction,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", pirateFaction)
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(1, delta.changes.size)
        assertEquals(1, delta.changes["w1"])
        assertFalse(delta.changes.containsKey("w2"))
        assertEquals("trade_witness", delta.reason)
    }

    @kotlin.test.Test
    fun `skip: marketFaction == "player" → no delta`() {
        // Игрок не может торговать сам с собой.
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = "player",
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = "player",
            witnesses = listOf(WitnessRef("w1", "player"))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `skip: marketFaction == null → no delta`() {
        // Нет factionId у рынка.
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = null,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = null,
            witnesses = listOf(WitnessRef("w1", "merchants"))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `no witnesses → no delta`() {
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = merchantFaction,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = merchantFaction,
            witnesses = emptyList()
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `witness of different faction → no delta`() {
        // Пират не получает delta от торговли с merchants.
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = merchantFaction,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = merchantFaction,
            witnesses = listOf(WitnessRef("w1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `multiple market-faction witnesses → all receive +1`() {
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = merchantFaction,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = merchantFaction,
            witnesses = listOf(
                WitnessRef("w1", merchantFaction),
                WitnessRef("w2", merchantFaction),
                WitnessRef("w3", merchantFaction),
                WitnessRef("w4", pirateFaction) // skip
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(3, delta.changes.size)
        delta.changes.forEach { (actorId, value) ->
            if (actorId != "w4") {
                assertEquals(1, value)
            }
        }
    }

    @kotlin.test.Test
    fun `TradeRule does not affect PlayerState.reputation — only factionOpinions`() {
        // TradeRule работает только с factionOpinions (через ReputationDelta).
        // PlayerState.reputation[faction] обновляется через PlayerEngine.setReputation(),
        // а не через ReputationEngine.
        // Это разные матрицы, не путаются.
        val event = TradeCompletedEvent(
            eventId = "e1", timestampMs = 1000L,
            playerId = "local_player",
            marketFaction = merchantFaction,
            systemId = "sol",
            type = "buy",
            templateId = "module_mk1",
            qty = 1
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = null,
            targetFaction = merchantFaction,
            witnesses = listOf(WitnessRef("w1", merchantFaction))
        )

        val delta = rule.computeDelta(event, context)

        // Delta применяется к factionOpinions[witnessId][playerFaction],
        // а не к PlayerState.reputation[factionId].
        assertEquals(1, delta.changes.size)
        assertEquals(1, delta.changes["w1"])
    }
}

class BetrayalRuleTest {

    private val rule = BetrayalRule()

    private val pirateFaction = "pirates"

    // --- appliesTo ---

    @kotlin.test.Test
    fun `appliesTo returns true for BetrayalEvent`() {
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "pirate1", victimId = "pirate2",
            faction = pirateFaction,
            systemId = "sol"
        )
        assertTrue(rule.appliesTo(event))
    }

    @kotlin.test.Test
    fun `appliesTo returns false for non-BetrayalEvent`() {
        val event = ProjectileHitEvent(
            eventId = "e2", timestampMs = 1000L,
            shooterId = "shooter1", targetId = "target1",
            damage = 10, shieldAbsorbed = 0, hullDamage = 10, systemId = "sol"
        )
        assertFalse(rule.appliesTo(event))
    }

    // --- BetrayalRule produces -30 for same-faction witnesses ---

    @kotlin.test.Test
    fun `witness of same faction receives -30 delta`() {
        // Пират атакует пирата → другие пираты получают -30 о пиратах.
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "pirate1", victimId = "pirate2",
            faction = pirateFaction,
            systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(
                WitnessRef("w1", pirateFaction),
                WitnessRef("w2", "merchants")
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(1, delta.changes.size)
        assertEquals(-30, delta.changes["w1"])
        assertFalse(delta.changes.containsKey("w2"))
        assertEquals("betrayal_witness", delta.reason)
    }

    @kotlin.test.Test
    fun `attacker not updated in own factionOpinions`() {
        // Attacker НЕ получает delta в own factionOpinions.
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "pirate1", victimId = "pirate2",
            faction = pirateFaction,
            systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(WitnessRef("pirate1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        // Attacker (pirate1) — witness той же фракции, но skip (attackerId == attackerId).
        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `self-betrayal (attackerId == victimId) → no delta`() {
        // shooterId == targetId → самоубийство → skip.
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "ship1", victimId = "ship1",
            faction = pirateFaction,
            systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(WitnessRef("w1", pirateFaction))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `no witnesses → no delta`() {
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "pirate1", victimId = "pirate2",
            faction = pirateFaction,
            systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = emptyList()
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `witness of different faction → no delta`() {
        // Торговец не получает delta от пиратского предательства.
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "pirate1", victimId = "pirate2",
            faction = pirateFaction,
            systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(WitnessRef("w1", "merchants"))
        )

        val delta = rule.computeDelta(event, context)

        assertTrue(delta.isEmpty())
    }

    @kotlin.test.Test
    fun `multiple same-faction witnesses → all receive -30`() {
        val event = BetrayalEvent(
            eventId = "e1", timestampMs = 1000L,
            attackerId = "pirate1", victimId = "pirate2",
            faction = pirateFaction,
            systemId = "sol"
        )
        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = 0L,
            playerId = "local_player",
            shooterFaction = pirateFaction,
            targetFaction = pirateFaction,
            witnesses = listOf(
                WitnessRef("w1", pirateFaction),
                WitnessRef("w2", pirateFaction),
                WitnessRef("w3", pirateFaction),
                WitnessRef("w4", "merchants") // skip
            )
        )

        val delta = rule.computeDelta(event, context)

        assertEquals(3, delta.changes.size)
        delta.changes.forEach { (actorId, value) ->
            if (actorId != "w4") {
                assertEquals(-30, value)
            }
        }
    }

    @kotlin.test.Test
    fun `betrayal delta stronger than cross-faction kill (-30 vs -25)`() {
        // Предательство (-30) сильнее обычного убийства (-25).
        // Это отражает серьёзность внутрифракционной атаки.
        val betrayalDelta = BetrayalRule().computeDelta(
            BetrayalEvent(
                eventId = "e1", timestampMs = 1000L,
                attackerId = "pirate1", victimId = "pirate2",
                faction = pirateFaction,
                systemId = "sol"
            ),
            ReputationContext(
                currentReputation = emptyMap(),
                currentTick = 0L,
                playerId = "local_player",
                shooterFaction = pirateFaction,
                targetFaction = pirateFaction,
                witnesses = listOf(WitnessRef("w1", pirateFaction))
            )
        )

        assertEquals(-30, betrayalDelta.changes.values.first())
    }
}
