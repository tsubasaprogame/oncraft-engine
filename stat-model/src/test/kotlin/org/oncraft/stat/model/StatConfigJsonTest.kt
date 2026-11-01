package org.oncraft.stat.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StatConfigJsonTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val corelibJson = """
        {
          "statSchema": {
            "defaultThreshold": 50,
            "defaultPersonalFailBelow": 25,
            "skewedMin": 25,
            "skewedMax": 49,
            "teamThresholds": {"1": 240, "2": 440, "3": 690, "4": 930},
            "active": ["stability", "speed", "compat"],
            "parameters": [
              {"id": "stability", "name": "Stability", "icon": "1",
               "displayOrder": 1, "start": 15, "visibleFromDay": 1},
              {"id": "speed", "name": "Speed", "icon": "2",
               "displayOrder": 2, "start": 15, "visibleFromDay": 3},
              {"id": "compat", "name": "Compatibility", "icon": "3",
               "displayOrder": 3, "start": 15, "visibleFromDay": 3}
            ]
          },
          "resourceSchema": {
            "resources": [
              {"id": "energy", "name": "Energy", "icon": "E",
               "kind": "RESOURCE", "displayOrder": 1, "start": 100, "max": 100},
              {"id": "burnout", "name": "Burnout", "icon": "F",
               "kind": "RESOURCE", "displayOrder": 2, "start": 0, "max": 100},
              {"id": "bid", "name": "Bid", "icon": "B",
               "kind": "MODIFIER", "displayOrder": 3, "start": 20}
            ]
          },
          "statRollSpec": {
            "dieSize": 20, "minBonus": 8, "maxBonus": 18,
            "critMin": 19, "critBonus": 25,
            "failMax": 2, "failPenalty": -5
          }
        }
    """.trimIndent()

    @Test
    fun deserialize_corelib_config() {
        val config: StatConfig = mapper.readValue(corelibJson)

        assertEquals(setOf(StatId.STABILITY, StatId.SPEED, StatId.COMPAT), config.schema.active)
        assertEquals(3, config.schema.parameters.size)
        assertEquals(3, config.resources.resources.size)
        assertEquals(240, config.schema.teamThreshold(1))
        assertEquals(930, config.schema.teamThreshold(4))
        assertEquals(20, config.roll.dieSize)
    }

    @Test
    fun deserialized_config_is_valid() {
        val config: StatConfig = mapper.readValue(corelibJson)
        val issues = config.validate()
        assertTrue(issues.none { it.severity == StatSeverity.ERROR },
            "Expected no ERROR, got: $issues")
    }

    @Test
    fun visible_from_day_filters_correctly() {
        val config: StatConfig = mapper.readValue(corelibJson)

        val day1 = config.schema.visibleFrom(1)
        assertEquals(listOf(StatId.STABILITY), day1.map { it.id })

        val day3 = config.schema.visibleFrom(3)
        assertEquals(
            listOf(StatId.STABILITY, StatId.SPEED, StatId.COMPAT),
            day3.map { it.id }
        )
    }

    @Test
    fun unknown_fields_are_ignored() {
        val withExtra = corelibJson.replaceFirst(
            "\"statSchema\": {",
            "\"statSchema\": { \"futureField\": \"ignored\","
        )
        val config: StatConfig = mapper.readValue(withExtra)
        assertNotNull(config.schema)
    }

    @Test
    fun threshold_falls_back_to_default() {
        val config: StatConfig = mapper.readValue(corelibJson)
        // В JSON у параметров threshold не задан -> берется defaultThreshold
        assertEquals(50, config.schema.thresholdOf(StatId.STABILITY))
        assertEquals(25, config.schema.failBelowOf(StatId.STABILITY))
    }
}
