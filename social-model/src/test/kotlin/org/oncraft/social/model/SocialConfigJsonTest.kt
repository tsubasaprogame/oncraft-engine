package org.oncraft.social.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import org.oncraft.stat.model.StatId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocialConfigJsonTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val corelibJson = """
        {
          "schema": {
            "actions": [
              {
                "id": "help", "name": "Помочь", "icon": "H",
                "displayOrder": 1, "requiresTarget": true,
                "cost": {"deltas": [
                  {"id": "energy", "amount": -15},
                  {"id": "bid",    "amount": -5}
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
                  {"target": "SELF",   "statId": null, "minAmount": -10, "maxAmount": 15},
                  {"target": "TARGET", "statId": null, "minAmount": -5,  "maxAmount": -5}
                ],
                "risk": {"caughtFlag": "caught_stealing", "requiredWitnesses": 2}
              },
              {
                "id": "silent", "name": "Молчать", "icon": "-",
                "displayOrder": 4, "requiresTarget": false,
                "cost": {"deltas": []}, "effects": [], "risk": {}
              },
              {
                "id": "witness", "name": "Свидетельствовать", "icon": "W",
                "displayOrder": 5, "requiresTarget": true,
                "cost": {"deltas": []}, "effects": [], "risk": {},
                "specialRole": "witness"
              }
            ]
          },
          "defaultWitnessCount": 2,
          "defaultWitnessProbability": 0.5
        }
    """.trimIndent()

    @Test
    fun deserialize_corelib_social() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        assertEquals(5, cfg.schema.actions.size)
        assertEquals(2, cfg.defaultWitnessCount)
    }

    @Test
    fun deserialized_config_is_valid() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val issues = cfg.validate()
        assertTrue(
            issues.none { it.severity == SocialSeverity.ERROR },
            "Expected no ERROR, got: $issues"
        )
    }

    @Test
    fun find_help_action_has_expected_fields() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val help = cfg.schema.findAction(SocialActionId.HELP)
        assertNotNull(help)
        assertEquals("Помочь", help.name)
        assertTrue(help.requiresTarget)
        assertEquals(2, help.cost.deltas.size)
        assertEquals(1, help.effects.size)
        assertEquals(SocialEffectTarget.TARGET, help.effects[0].target)
        assertNull(help.effects[0].statId)
        assertEquals(15, help.effects[0].minAmount)
        assertEquals(15, help.effects[0].maxAmount)
        assertTrue(help.effects[0].isFixed)
    }

    @Test
    fun find_lie_action_has_caught_flag() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val lie = cfg.schema.findAction(SocialActionId.LIE)
        assertNotNull(lie)
        assertEquals("caught_lying", lie.risk.caughtFlag)
        assertEquals(2, lie.risk.requiredWitnesses)
    }

    @Test
    fun find_steal_action_has_caught_stealing() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val steal = cfg.schema.findAction(SocialActionId.STEAL)
        assertNotNull(steal)
        assertEquals("caught_stealing", steal.risk.caughtFlag)
        assertEquals(2, steal.risk.requiredWitnesses)
        assertEquals(2, steal.effects.size)
    }

    @Test
    fun silent_does_not_require_target() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val silent = cfg.schema.findAction(SocialActionId.SILENT)
        assertNotNull(silent)
        assertEquals(false, silent.requiresTarget)
        assertTrue(silent.effects.isEmpty())
    }

    @Test
    fun witness_action_has_special_role() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val witness = cfg.schema.findBySpecialRole("witness")
        assertNotNull(witness)
        assertEquals(SocialActionId.WITNESS, witness.id)
        assertTrue(witness.requiresTarget)
        assertTrue(witness.effects.isEmpty())
    }

    @Test
    fun ordered_returns_by_display_order() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val ordered = cfg.schema.ordered()
        assertEquals(
            listOf(
                SocialActionId.HELP,
                SocialActionId.LIE,
                SocialActionId.STEAL,
                SocialActionId.SILENT,
                SocialActionId.WITNESS
            ),
            ordered.map { it.id }
        )
    }

    @Test
    fun target_required_filter_excludes_silent() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val required = cfg.schema.targetRequired()
        val free = cfg.schema.targetFree()
        assertTrue(required.none { it.id == SocialActionId.SILENT })
        assertEquals(listOf(SocialActionId.SILENT), free.map { it.id })
    }

    @Test
    fun unknown_fields_are_ignored() {
        val withExtra = corelibJson.replaceFirst(
            "\"defaultWitnessCount\": 2",
            "\"defaultWitnessCount\": 2, \"futureField\": \"ignored\""
        )
        val cfg: SocialConfig = mapper.readValue(withExtra)
        assertNotNull(cfg.schema)
    }

    @Test
    fun cost_deltas_reference_stat_ids() {
        val cfg: SocialConfig = mapper.readValue(corelibJson)
        val help = cfg.schema.findAction(SocialActionId.HELP)!!
        val costIds = help.cost.deltas.map { it.id }.toSet()
        assertEquals(setOf(StatId.ENERGY, StatId.BID), costIds)
    }
}
