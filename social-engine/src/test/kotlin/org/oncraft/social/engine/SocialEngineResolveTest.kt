package org.oncraft.social.engine

import kotlin.random.Random
import org.junit.jupiter.api.Test
import org.oncraft.social.model.*
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SocialEngineResolveTest {

    // ── fixtures ──

    private val activeStats = listOf(
        StatId.STABILITY,
        StatId.SPEED,
        StatId.COMPAT
    )

    private val config = SocialConfig(
        schema = SocialSchema(emptyList()),
        defaultWitnessCount = 2,
        defaultWitnessProbability = 0.5
    )

    private fun helpAction() = SocialActionSpec(
        id = SocialActionId.HELP,
        name = "Помочь",
        icon = "H",
        displayOrder = 1,
        requiresTarget = true,
        cost = SocialCost(listOf(
            StatDelta(StatId.ENERGY, -15),
            StatDelta(StatId.BID, -5)
        )),
        effects = listOf(SocialEffect(
            SocialEffectTarget.TARGET, null, 15, 15
        )),
        risk = SocialRisk()
    )

    private fun lieAction() = SocialActionSpec(
        id = SocialActionId.LIE,
        name = "Соврать",
        icon = "L",
        displayOrder = 2,
        requiresTarget = true,
        cost = SocialCost(listOf(StatDelta(StatId.BID, 5))),
        effects = listOf(SocialEffect(
            SocialEffectTarget.SELF, null, 5, 5
        )),
        risk = SocialRisk(caughtFlag = "caught_lying", requiredWitnesses = 2)
    )

    private fun stealAction() = SocialActionSpec(
        id = SocialActionId.STEAL,
        name = "Украсть",
        icon = "S",
        displayOrder = 3,
        requiresTarget = true,
        cost = SocialCost(listOf(StatDelta(StatId.BID, -5))),
        effects = listOf(
            SocialEffect(SocialEffectTarget.SELF, null, -10, 15),
            SocialEffect(SocialEffectTarget.TARGET, null, -5, -5)
        ),
        risk = SocialRisk(caughtFlag = "caught_stealing", requiredWitnesses = 2)
    )

    private fun silentAction() = SocialActionSpec(
        id = SocialActionId.SILENT,
        name = "Молчать",
        icon = "-",
        displayOrder = 4,
        requiresTarget = false,
        cost = SocialCost(),
        effects = emptyList(),
        risk = SocialRisk()
    )

    private fun resolve(
        action: SocialActionSpec = helpAction(),
        candidateIds: List<String> = listOf("bot_1", "bot_2", "bot_3"),
        actorId: String = "player",
        targetId: String? = "target",
        systemId: String? = "sol",
        atTick: Long = 100L,
        rng: Random = Random(42),
        probability: Double = 0.0
    ) = SocialEngine.resolve(
        action = action,
        config = config.copy(defaultWitnessProbability = probability),
        activeStats = activeStats,
        candidateWitnessIds = candidateIds,
        actorId = actorId,
        targetId = targetId,
        systemId = systemId,
        atTick = atTick,
        rng = rng
    )

    // ── help action ──

    @Test
    fun resolve_help_returns_cost_and_target_deltas() {
        val result = resolve(helpAction())
        assertEquals(SocialActionId.HELP, result.action)
        assertEquals(2, result.costDeltas.size)
        assertEquals(0, result.selfEffectDeltas.size)
        assertEquals(1, result.targetEffectDeltas.size)
        assertEquals(15, result.targetEffectDeltas[0].amount)
        assertEquals(0, result.witnesses.size)
        assertEquals(null, result.caughtFlag)
    }

    // ── lie action ──

    @Test
    fun resolve_lie_returns_self_effect() {
        val result = resolve(lieAction())
        assertEquals(SocialActionId.LIE, result.action)
        assertEquals(1, result.selfEffectDeltas.size)
        assertEquals(5, result.selfEffectDeltas[0].amount)
        assertEquals(0, result.targetEffectDeltas.size)
    }

    @Test
    fun resolve_lie_caught_with_enough_witnesses() {
        // probability=1.0 → all candidates witness
        val cfg = config.copy(defaultWitnessProbability = 1.0)
        val result = SocialEngine.resolve(
            action = lieAction(),
            config = cfg,
            activeStats = activeStats,
            candidateWitnessIds = listOf("w1", "w2", "w3"),
            actorId = "player",
            targetId = "target",
            systemId = "sol",
            atTick = 100L,
            rng = Random(1)
        )
        assertEquals(3, result.witnesses.size)
        assertEquals("caught_lying", result.caughtFlag)
        assertTrue(result.wasCaught)
    }

    @Test
    fun resolve_lie_not_caught_with_few_witnesses() {
        // probability=0.0 → no witnesses
        val cfg = config.copy(defaultWitnessProbability = 0.0)
        val result = SocialEngine.resolve(
            action = lieAction(),
            config = cfg,
            activeStats = activeStats,
            candidateWitnessIds = listOf("w1", "w2", "w3"),
            actorId = "player",
            targetId = "target",
            systemId = "sol",
            atTick = 100L,
            rng = Random(1)
        )
        assertTrue(result.witnesses.isEmpty())
        assertEquals(null, result.caughtFlag)
        assertFalse(result.wasCaught)
    }

    // ── steal action ──

    @Test
    fun resolve_steal_returns_self_and_target_deltas() {
        val result = resolve(stealAction())
        assertEquals(SocialActionId.STEAL, result.action)
        assertEquals(1, result.selfEffectDeltas.size)
        assertEquals(1, result.targetEffectDeltas.size)
        assertEquals(-5, result.targetEffectDeltas[0].amount)
    }

    // ── silent action (target-free) ──

    @Test
    fun resolve_silent_no_effects_and_no_target() {
        val result = resolve(silentAction(), targetId = null)
        assertEquals(SocialActionId.SILENT, result.action)
        assertEquals(0, result.costDeltas.size)
        assertEquals(0, result.selfEffectDeltas.size)
        assertEquals(0, result.targetEffectDeltas.size)
        assertEquals(null, result.targetId)
    }

    // ── determinism ──

    @Test
    fun resolve_deterministic_with_same_seed() {
        val r1 = resolve(rng = Random(99))
        val r2 = resolve(rng = Random(99))
        assertEquals(r1.costDeltas, r2.costDeltas)
        assertEquals(r1.selfEffectDeltas, r2.selfEffectDeltas)
        assertEquals(r1.targetEffectDeltas, r2.targetEffectDeltas)
        assertEquals(r1.witnesses, r2.witnesses)
        assertEquals(r1.caughtFlag, r2.caughtFlag)
    }

    // ── witness resolution ──

    @Test
    fun empty_candidate_ids_means_no_witnesses() {
        val result = resolve(
            lieAction(),
            candidateIds = emptyList()
        )
        assertTrue(result.witnesses.isEmpty())
        assertEquals(null, result.caughtFlag)
    }

    @Test
    fun actor_excluded_from_witnesses() {
        val cfg = config.copy(defaultWitnessProbability = 1.0)
        val result = SocialEngine.resolve(
            action = lieAction(),
            config = cfg,
            activeStats = activeStats,
            candidateWitnessIds = listOf("player", "w1", "w2"),
            actorId = "player",
            targetId = "target",
            systemId = "sol",
            atTick = 100L,
            rng = Random(1)
        )
        // "player" excluded, w1 and w2 should be witnesses
        assertEquals(2, result.witnesses.size)
        assertTrue(result.witnesses.contains("w1"))
        assertTrue(result.witnesses.contains("w2"))
        assertFalse(result.witnesses.contains("player"))
    }

    // ── tick propagation ──

    @Test
    fun at_tick_propagated_to_result() {
        val result = resolve(atTick = 42L)
        assertEquals(42L, result.atTick)
    }

    // ── no risk action ──

    @Test
    fun action_without_risk_has_no_caught_flag() {
        val result = resolve(helpAction())
        assertEquals(null, result.caughtFlag)
        assertFalse(result.wasCaught)
    }

    // ── requiredWitnesses threshold ──

    @Test
    fun caught_when_witnesses_meet_threshold() {
        val cfg = config.copy(defaultWitnessProbability = 1.0)
        val action = SocialActionSpec(
            id = SocialActionId.LIE,
            name = "Lie",
            icon = "L",
            displayOrder = 2,
            requiresTarget = true,
            cost = SocialCost(),
            effects = listOf(SocialEffect(SocialEffectTarget.SELF, StatId.STABILITY, 5, 5)),
            risk = SocialRisk(caughtFlag = "caught", requiredWitnesses = 2)
        )
        val result = SocialEngine.resolve(
            action = action,
            config = cfg,
            activeStats = activeStats,
            candidateWitnessIds = listOf("w1", "w2"),
            actorId = "player",
            targetId = "target",
            systemId = "sol",
            atTick = 100L,
            rng = Random(1)
        )
        assertEquals(2, result.witnesses.size)
        assertEquals("caught", result.caughtFlag)
    }

    @Test
    fun not_caught_when_witnesses_below_threshold() {
        val cfg = config.copy(defaultWitnessProbability = 1.0)
        val action = SocialActionSpec(
            id = SocialActionId.LIE,
            name = "Lie",
            icon = "L",
            displayOrder = 2,
            requiresTarget = true,
            cost = SocialCost(),
            effects = listOf(SocialEffect(SocialEffectTarget.SELF, StatId.STABILITY, 5, 5)),
            risk = SocialRisk(caughtFlag = "caught", requiredWitnesses = 3)
        )
        val result = SocialEngine.resolve(
            action = action,
            config = cfg,
            activeStats = activeStats,
            candidateWitnessIds = listOf("w1", "w2"),
            actorId = "player",
            targetId = "target",
            systemId = "sol",
            atTick = 100L,
            rng = Random(1)
        )
        assertEquals(2, result.witnesses.size)
        assertEquals(null, result.caughtFlag) // 2 < 3
    }
}

private fun assertFalse(cond: Boolean) {
    if (cond) throw AssertionError("Expected false, got true")
}
