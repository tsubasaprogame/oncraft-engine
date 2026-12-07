package org.oncraft.social.engine

import kotlin.random.Random
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import org.oncraft.event.model.CaughtLyingEvent
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.SocialActionAppliedEvent
import org.oncraft.social.model.SocialActionId
import org.oncraft.social.model.SocialConfig
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SocialAdapterTest {

    private fun loadConfig(): SocialConfig {
        val jackson = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        val json = """
            {
              "schema": {
                "actions": [
                  {
                    "id": "lie", "name": "L", "icon": "L",
                    "displayOrder": 1, "requiresTarget": true,
                    "cost": {"deltas": [{"id": "bid", "amount": 5}]},
                    "effects": [
                      {"target": "SELF", "statId": null, "minAmount": 5, "maxAmount": 5}
                    ],
                    "risk": {"caughtFlag": "caught_lying", "requiredWitnesses": 2}
                  },
                  {
                    "id": "silent", "name": "S", "icon": "S",
                    "displayOrder": 2, "requiresTarget": false,
                    "cost": {"deltas": []}, "effects": [], "risk": {}
                  }
                ]
              },
              "defaultWitnessCount": 2,
              "defaultWitnessProbability": 1.0
            }
        """.trimIndent()
        return jackson.readValue(json, SocialConfig::class.java)
    }

    private val activeStats = listOf(
        org.oncraft.stat.model.StatId.STABILITY,
        org.oncraft.stat.model.StatId.SPEED,
        org.oncraft.stat.model.StatId.COMPAT
    )
    private val candidates = listOf("bot_1", "bot_2", "bot_3")

    @Test
    fun resolve_silent_does_not_publish_caught_event() {
        val bus = InMemoryEventBus()
        val caught = mutableListOf<Any>()
        bus.subscribe("social.caught_lying") { caught += it }

        val adapter = SocialAdapter(bus) { candidates }
        val cfg = loadConfig()
        val silent = cfg.schema.findAction(SocialActionId.SILENT)!!

        val result = adapter.resolve(
            action = silent, actorId = "player", targetId = null,
            activeStats = activeStats, config = cfg, systemId = "sol",
            tick = 100L, rng = Random(1)
        )
        assertEquals(false, result.wasCaught)
        assertTrue(caught.isEmpty())
    }

    @Test
    fun resolve_lie_publishes_action_applied() {
        val bus = InMemoryEventBus()
        val applied = mutableListOf<SocialActionAppliedEvent>()
        bus.subscribe("social.action_applied") { applied += it as SocialActionAppliedEvent }

        val adapter = SocialAdapter(bus) { candidates }
        val cfg = loadConfig()
        val lie = cfg.schema.findAction(SocialActionId.LIE)!!

        adapter.resolve(
            action = lie, actorId = "player", targetId = "bot_1",
            activeStats = activeStats, config = cfg, systemId = "sol",
            tick = 200L, rng = Random(1)
        )

        assertEquals(1, applied.size)
        val ev = applied[0]
        assertEquals("player", ev.actorId)
        assertEquals("bot_1", ev.targetId)
        assertEquals("lie", ev.actionId)
        assertEquals(200L, ev.atTick)
    }

    @Test
    fun resolve_lie_caught_publishes_caught_lying() {
        val bus = InMemoryEventBus()
        val caught = mutableListOf<CaughtLyingEvent>()
        bus.subscribe("social.caught_lying") { caught += it as CaughtLyingEvent }

        // probability=1.0 → все трое свидетели, гарантированная поимка
        val adapter = SocialAdapter(bus) { candidates }
        val cfg = loadConfig()
        val lie = cfg.schema.findAction(SocialActionId.LIE)!!

        val result = adapter.resolve(
            action = lie, actorId = "player", targetId = "bot_1",
            activeStats = activeStats, config = cfg, systemId = "sol",
            tick = 300L, rng = Random(1)
        )

        assertTrue(result.wasCaught)
        assertEquals(1, caught.size)
        assertEquals("player", caught[0].actorId)
        assertEquals(3, caught[0].witnesses.size)
    }

    @Test
    fun candidate_provider_called_each_resolve() {
        val bus = InMemoryEventBus()
        var calls = 0
        val adapter = SocialAdapter(bus) {
            calls++
            candidates
        }
        val cfg = loadConfig()
        val silent = cfg.schema.findAction(SocialActionId.SILENT)!!

        adapter.resolve(
            silent, "player", null, activeStats, cfg, "sol", 1L, Random(1)
        )
        adapter.resolve(
            silent, "player", null, activeStats, cfg, "sol", 2L, Random(1)
        )
        assertEquals(2, calls)
    }

    @Test
    fun resolve_returns_full_result() {
        val bus = InMemoryEventBus()
        val adapter = SocialAdapter(bus) { candidates }
        val cfg = loadConfig()
        val lie = cfg.schema.findAction(SocialActionId.LIE)!!

        val result = adapter.resolve(
            lie, "player", "bot_1", activeStats, cfg, "sol", 500L, Random(42)
        )
        assertNotNull(result)
        assertEquals(SocialActionId.LIE, result.action)
        assertEquals("player", result.actorId)
        assertEquals("bot_1", result.targetId)
        assertEquals(500L, result.atTick)
    }
}
