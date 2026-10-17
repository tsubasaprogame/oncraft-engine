package org.oncraft.app.source

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.stat.model.RollOutcome
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatIssue
import org.oncraft.stat.model.StatSeverity
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileStatConfigSourceTest {

    @TempDir
    lateinit var tempDir: java.nio.file.Path

    private fun writeJson(name: String, content: String) {
        Files.writeString(tempDir.resolve(name), content)
    }

    @Test
    fun missing_directory_returns_empty_map() {
        val source = FileStatConfigSource(tempDir.resolve("nonexistent"))
        val result = source.load()
        assertTrue(result is org.oncraft.core.errors.Result.Success<*>)
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value
        assertTrue(map.isEmpty())
    }

    @Test
    fun empty_directory_returns_empty_map() {
        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value
        assertTrue(map.isEmpty())
    }

    @Test
    fun loads_valid_corelib_json() {
        writeJson("corelib.json", """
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
                   "kind": "RESOURCE", "displayOrder": 1,
                   "start": 100, "max": 100, "min": 0},
                  {"id": "burnout", "name": "Burnout", "icon": "F",
                   "kind": "RESOURCE", "displayOrder": 2,
                   "start": 0, "max": 100, "min": 0},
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
        """.trimIndent())

        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value

        assertEquals(1, map.size)
        val config = map["corelib"]
        assertNotNull(config)

        // Check schema
        assertEquals(setOf(StatId.STABILITY, StatId.SPEED, StatId.COMPAT), config.schema.active)
        assertEquals(3, config.schema.parameters.size)
        assertEquals(3, config.resources.resources.size)
        assertEquals(240, config.schema.teamThreshold(1))
        assertEquals(930, config.schema.teamThreshold(4))
        assertEquals(20, config.roll.dieSize)
    }

    @Test
    fun loaded_config_validates_without_errors() {
        writeJson("corelib.json", """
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
                   "kind": "RESOURCE", "displayOrder": 1,
                   "start": 100, "max": 100, "min": 0},
                  {"id": "burnout", "name": "Burnout", "icon": "F",
                   "kind": "RESOURCE", "displayOrder": 2,
                   "start": 0, "max": 100, "min": 0},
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
        """.trimIndent())

        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value
        val config = map["corelib"]!!
        val issues = config.validate()
        assertTrue(issues.none { it.severity == StatSeverity.ERROR },
            "Expected no ERROR, got: $issues")
    }

    @Test
    fun visible_from_day_filters_correctly() {
        writeJson("corelib.json", """
            {
              "statSchema": {
                "defaultThreshold": 50,
                "defaultPersonalFailBelow": 25,
                "skewedMin": 25,
                "skewedMax": 49,
                "teamThresholds": {"1": 240},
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
              "resourceSchema": {"resources": []},
              "statRollSpec": {"dieSize": 20}
            }
        """.trimIndent())

        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val config = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value["corelib"]!!

        val day1 = config.schema.visibleFrom(1)
        assertEquals(1, day1.size)
        assertEquals(StatId.STABILITY, day1[0].id)

        val day3 = config.schema.visibleFrom(3)
        assertEquals(3, day3.size)
        assertEquals(listOf(StatId.STABILITY, StatId.SPEED, StatId.COMPAT), day3.map { it.id })
    }

    @Test
    fun broken_json_is_skipped() {
        writeJson("broken.json", "{ this is not valid json {{{")
        writeJson("good.json", """
            {
              "statSchema": {
                "defaultThreshold": 50,
                "defaultPersonalFailBelow": 25,
                "skewedMin": 25,
                "skewedMax": 49,
                "teamThresholds": {"1": 240},
                "active": ["stability"],
                "parameters": [
                  {"id": "stability", "name": "Stability", "icon": "1",
                   "displayOrder": 1, "start": 15}
                ]
              },
              "resourceSchema": {"resources": []},
              "statRollSpec": {"dieSize": 20}
            }
        """.trimIndent())

        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value

        // Only good.json should be loaded, broken.json skipped
        assertEquals(1, map.size)
        assertTrue(map.containsKey("good"))
        assertTrue(!map.containsKey("broken"))
    }

    @Test
    fun multiple_files_loaded() {
        writeJson("corelib.json", """
            {
              "statSchema": {
                "defaultThreshold": 50,
                "defaultPersonalFailBelow": 25,
                "skewedMin": 25,
                "skewedMax": 49,
                "teamThresholds": {"1": 240},
                "active": ["stability"],
                "parameters": [
                  {"id": "stability", "name": "Stability", "icon": "1",
                   "displayOrder": 1, "start": 15}
                ]
              },
              "resourceSchema": {"resources": []},
              "statRollSpec": {"dieSize": 20}
            }
        """.trimIndent())

        writeJson("custom.json", """
            {
              "statSchema": {
                "defaultThreshold": 100,
                "defaultPersonalFailBelow": 50,
                "skewedMin": 50,
                "skewedMax": 99,
                "teamThresholds": {"1": 500},
                "active": ["speed"],
                "parameters": [
                  {"id": "speed", "name": "Speed", "icon": "S",
                   "displayOrder": 1, "start": 20}
                ]
              },
              "resourceSchema": {"resources": []},
              "statRollSpec": {"dieSize": 10}
            }
        """.trimIndent())

        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value

        assertEquals(2, map.size)
        assertEquals(240, map["corelib"]!!.schema.teamThreshold(1))
        assertEquals(500, map["custom"]!!.schema.teamThreshold(1))
        assertEquals(10, map["custom"]!!.roll.dieSize)
    }

    @Test
    fun non_json_files_are_ignored() {
        Files.writeString(tempDir.resolve("readme.txt"), "hello")
        Files.writeString(tempDir.resolve("data.json"), """
            {
              "statSchema": {
                "defaultThreshold": 50,
                "defaultPersonalFailBelow": 25,
                "skewedMin": 25,
                "skewedMax": 49,
                "teamThresholds": {"1": 240},
                "active": ["stability"],
                "parameters": [
                  {"id": "stability", "name": "Stability", "icon": "1",
                   "displayOrder": 1, "start": 15}
                ]
              },
              "resourceSchema": {"resources": []},
              "statRollSpec": {"dieSize": 20}
            }
        """.trimIndent())

        val source = FileStatConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, StatConfig>>).value

        assertEquals(1, map.size)
        assertTrue(map.containsKey("data"))
    }
}
