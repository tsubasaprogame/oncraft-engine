package org.oncraft.social.engine

import kotlin.random.Random
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import org.oncraft.event.model.CaughtLyingEvent
import org.oncraft.event.model.CaughtStealingEvent
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.SocialActionAppliedEvent
import org.oncraft.social.model.SocialActionId
import org.oncraft.social.model.SocialConfig
import org.oncraft.stat.model.StatId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Интеграционный тест: SocialAdapter + InMemoryEventBus + SocialEngine.resolve.
 *
 * Проверяет полный сценарий:
 *   1. SocialAdapter.resolve() вызывает SocialEngine.resolve()
 *   2. SocialEngine.publishes SocialActionAppliedEvent
 *   3. При caught — publishes CaughtLyingEvent / CaughtStealingEvent
 *   4. SocialResult содержит правильные дельты, свидетелей, caughtFlag
 *
 * Это финальный шаг TD-119.
 */
class SocialAdapterIntegrationTest {

    private fun loadCorelibConfig(): SocialConfig {
        val jackson = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        val json = """
            {
              "schema": {
                "actions": [
                  {
                    "id": "help", "name": "Помочь", "icon": "H",
                    "displayOrder": 1, "requiresTarget": true,
                    "cost": {"deltas": [
                      {"id": "energy", "amount": -15},
                      {"id": "bid", "amount": -5}
                    ]},
                    "effects": [
                      {"target": "TARGET", "statId": null,
                       "minAmount": 15, "maxAmount": 15}
                    ],
                    "risk": {}
                  },
                  {
                    "id": "lie", "name": "Соврать", "icon": "L",
                    "displayOrder": 2, "requiresTarget": true,
                    "cost": {"deltas": [{"id": "bid", "amount": 5}]},
                    "effects": [
                      {"target": "SELF", "statId": null,
                       "minAmount": 5, "maxAmount": 5}
                    ],
                    "risk": {"caughtFlag": "caught_lying", "requiredWitnesses": 2}
                  },
                  {
                    "id": "steal", "name": "Украсть", "icon": "S",
                    "displayOrder": 3, "requiresTarget": true,
                    "cost": {"deltas": [{"id": "bid", "amount": -5}]},
                    "effects": [
                      {"target": "SELF", "statId": null, "minAmount": -10, "maxAmount": 15},
                      {"target": "TARGET", "statId": null, "minAmount": -5, "maxAmount": -5}
                    ],
                    "risk": {"caughtFlag": "caught_stealing", "requiredWitnesses": 2}
                  },
                  {
                    "id": "silent", "name": "Молчать", "icon": "-",
                    "displayOrder": 4, "requiresTarget": false,
                    "cost": {"deltas": []}, "effects": [], "risk": {}
                  }
                ]
              },
              "defaultWitnessCount": 2,
              "defaultWitnessProbability": 0.5
            }
        """.trimIndent()
        return jackson.readValue(json, SocialConfig::class.java)
    }

    private val activeStats = listOf(
        StatId.STABILITY, StatId.SPEED, StatId.COMPAT
    )

    // ── Полный сценарий: help → no caught, events published ──

    @Test
    fun full_scenario_help_no_caught() {
        val bus = InMemoryEventBus()
        val appliedEvents = mutableListOf<SocialActionAppliedEvent>()
        val caughtEvents = mutableListOf<Any>()
        bus.subscribe("social.action_applied") { appliedEvents += it as SocialActionAppliedEvent }
        bus.subscribe("social.caught_lying") { caughtEvents += it }
        bus.subscribe("social.caught_stealing") { caughtEvents += it }

        val adapter = SocialAdapter(bus) { listOf("bot_1", "bot_2", "bot_3") }
        val cfg = loadCorelibConfig()
        val help = cfg.schema.findAction(SocialActionId.HELP)!!

        val result = adapter.resolve(
            action = help,
            actorId = "player",
            targetId = "bot_1",
            activeStats = activeStats,
            config = cfg,
            systemId = "sol",
            tick = 42L,
            rng = Random(1)
        )

        // Result корректен
        assertEquals(SocialActionId.HELP, result.action)
        assertEquals("player", result.actorId)
        assertEquals("bot_1", result.targetId)
        assertEquals(42L, result.atTick)
        assertEquals(2, result.costDeltas.size)
        assertEquals(0, result.selfEffectDeltas.size)
        assertEquals(1, result.targetEffectDeltas.size)
        assertEquals(15, result.targetEffectDeltas[0].amount)
        assertEquals(false, result.wasCaught)
        assertEquals(null, result.caughtFlag)

        // Событие applied опубликовано
        assertEquals(1, appliedEvents.size)
        val ev = appliedEvents[0]
        assertEquals("player", ev.actorId)
        assertEquals("bot_1", ev.targetId)
        assertEquals("help", ev.actionId)
        assertEquals("sol", ev.systemId)
        assertEquals(42L, ev.atTick)
        assertEquals(false, ev.wasCaught)
        assertEquals(null, ev.caughtFlag)

        // Специфичных событий caught нет
        assertTrue(caughtEvents.isEmpty())
    }

    // ── Полный сценарий: lie → caught with probability=1.0 ──

    @Test
    fun full_scenario_lie_caught_with_probability_one() {
        val bus = InMemoryEventBus()
        val appliedEvents = mutableListOf<SocialActionAppliedEvent>()
        val caughtEvents = mutableListOf<CaughtLyingEvent>()
        bus.subscribe("social.action_applied") { appliedEvents += it as SocialActionAppliedEvent }
        bus.subscribe("social.caught_lying") { caughtEvents += it as CaughtLyingEvent }

        // probability=1.0 → гарантированная поимка
        val cfg = loadCorelibConfig().copy(defaultWitnessProbability = 1.0)
        val adapter = SocialAdapter(bus) { listOf("w1", "w2", "w3") }
        val lie = cfg.schema.findAction(SocialActionId.LIE)!!

        val result = adapter.resolve(
            action = lie,
            actorId = "player",
            targetId = "target",
            activeStats = activeStats,
            config = cfg,
            systemId = "earth",
            tick = 100L,
            rng = Random(1)
        )

        // Result: caught
        assertTrue(result.wasCaught)
        assertEquals("caught_lying", result.caughtFlag)
        assertEquals(3, result.witnesses.size)
        assertTrue(result.witnesses.contains("w1"))
        assertTrue(result.witnesses.contains("w2"))
        assertTrue(result.witnesses.contains("w3"))

        // Событие applied
        assertEquals(1, appliedEvents.size)
        assertEquals(true, appliedEvents[0].wasCaught)
        assertEquals("caught_lying", appliedEvents[0].caughtFlag)

        // Событие caught_lying
        assertEquals(1, caughtEvents.size)
        assertEquals("player", caughtEvents[0].actorId)
        assertEquals("target", caughtEvents[0].targetId)
        assertEquals("earth", caughtEvents[0].systemId)
        assertEquals(100L, caughtEvents[0].atTick)
        assertEquals(3, caughtEvents[0].witnesses.size)
    }

    // ── Полный сценарий: steal → caught_stealing ──

    @Test
    fun full_scenario_steal_caught_stealing() {
        val bus = InMemoryEventBus()
        val caughtEvents = mutableListOf<CaughtStealingEvent>()
        bus.subscribe("social.caught_stealing") { caughtEvents += it as CaughtStealingEvent }

        val cfg = loadCorelibConfig().copy(defaultWitnessProbability = 1.0)
        val adapter = SocialAdapter(bus) { listOf("witness_1", "witness_2") }
        val steal = cfg.schema.findAction(SocialActionId.STEAL)!!

        val result = adapter.resolve(
            action = steal,
            actorId = "player",
            targetId = "victim",
            activeStats = activeStats,
            config = cfg,
            systemId = "mars",
            tick = 200L,
            rng = Random(1)
        )

        assertTrue(result.wasCaught)
        assertEquals("caught_stealing", result.caughtFlag)

        assertEquals(1, caughtEvents.size)
        assertEquals("player", caughtEvents[0].actorId)
        assertEquals("victim", caughtEvents[0].targetId)
        assertEquals("mars", caughtEvents[0].systemId)
    }

    // ── Полный сценарий: silent → no effects, no caught ──

    @Test
    fun full_scenario_silent_no_effects() {
        val bus = InMemoryEventBus()
        val appliedEvents = mutableListOf<SocialActionAppliedEvent>()
        bus.subscribe("social.action_applied") { appliedEvents += it as SocialActionAppliedEvent }

        val cfg = loadCorelibConfig().copy(defaultWitnessProbability = 0.0)
        val adapter = SocialAdapter(bus) { listOf("bot_1") }
        val silent = cfg.schema.findAction(SocialActionId.SILENT)!!

        val result = adapter.resolve(
            action = silent,
            actorId = "player",
            targetId = null,
            activeStats = activeStats,
            config = cfg,
            systemId = "sol",
            tick = 300L,
            rng = Random(1)
        )

        assertEquals(SocialActionId.SILENT, result.action)
        assertEquals(null, result.targetId)
        assertEquals(0, result.costDeltas.size)
        assertEquals(0, result.selfEffectDeltas.size)
        assertEquals(0, result.targetEffectDeltas.size)
        assertEquals(0, result.witnesses.size)
        assertEquals(false, result.wasCaught)

        assertEquals(1, appliedEvents.size)
        assertEquals(null, appliedEvents[0].targetId)
        assertEquals(false, appliedEvents[0].wasCaught)
    }

    // ── Детерминизм: одинаковый seed → одинаковый результат ──

    @Test
    fun full_scenario_deterministic_with_same_seed() {
        val cfg = loadCorelibConfig().copy(defaultWitnessProbability = 1.0)
        val lie = cfg.schema.findAction(SocialActionId.LIE)!!

        val result1 = SocialAdapter(InMemoryEventBus()) { listOf("w1", "w2") }
            .resolve(lie, "player", "target", activeStats, cfg, "sol", 100L, Random(42))

        val result2 = SocialAdapter(InMemoryEventBus()) { listOf("w1", "w2") }
            .resolve(lie, "player", "target", activeStats, cfg, "sol", 100L, Random(42))

        assertEquals(result1.action, result2.action)
        assertEquals(result1.actorId, result2.actorId)
        assertEquals(result1.targetId, result2.targetId)
        assertEquals(result1.costDeltas, result2.costDeltas)
        assertEquals(result1.selfEffectDeltas, result2.selfEffectDeltas)
        assertEquals(result1.witnesses, result2.witnesses)
        assertEquals(result1.caughtFlag, result2.caughtFlag)
    }

    // ── candidateProvider вызывается каждый раз ──

    @Test
    fun full_scenario_candidate_provider_fresh_each_resolve() {
        val bus = InMemoryEventBus()
        var callCount = 0
        var lastCandidates = emptyList<String>()
        val adapter = SocialAdapter(bus) {
            callCount++
            lastCandidates = listOf("fresh_1", "fresh_2", "fresh_3")
            lastCandidates
        }

        val cfg = loadCorelibConfig().copy(defaultWitnessProbability = 1.0)
        val lie = cfg.schema.findAction(SocialActionId.LIE)!!

        adapter.resolve(lie, "player", "target", activeStats, cfg, "sol", 1L, Random(1))
        adapter.resolve(lie, "player", "target", activeStats, cfg, "sol", 2L, Random(1))

        assertEquals(2, callCount)
        assertEquals(3, lastCandidates.size)
    }

    // ── Верификация: SocialConfig валиден ──

    @Test
    fun full_scenario_config_validates_clean() {
        val cfg = loadCorelibConfig()
        val issues = cfg.validate()
        val errors = issues.filter { it.severity == org.oncraft.social.model.SocialSeverity.ERROR }
        assertTrue(errors.isEmpty(), "Expected no ERROR in corelib config, got: $errors")
    }
}
