package org.oncraft.app.source

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.social.model.SocialConfig
import org.oncraft.social.model.SocialSeverity
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileSocialConfigSourceTest {

    @TempDir
    lateinit var tempDir: java.nio.file.Path

    private fun writeJson(name: String, content: String) {
        Files.writeString(tempDir.resolve(name), content)
    }

    @Test
    fun missing_directory_returns_empty_map() {
        val source = FileSocialConfigSource(tempDir.resolve("nonexistent"))
        val result = source.load()
        assertTrue(result is org.oncraft.core.errors.Result.Success<*>)
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value
        assertTrue(map.isEmpty())
    }

    @Test
    fun empty_directory_returns_empty_map() {
        val source = FileSocialConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value
        assertTrue(map.isEmpty())
    }

    @Test
    fun loads_valid_corelib_json() {
        writeJson("corelib.json", """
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
                  },
                  {
                    "id": "witness", "name": "Свидетельствовать", "icon": "W",
                    "displayOrder": 5, "requiresTarget": true,
                    "cost": {"deltas": []}, "effects": [], "risk": {},
                    "specialRole": "witness"
                  }
                ]
              },
              "defaultWitnessCount": 2
            }
        """.trimIndent())

        val source = FileSocialConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value

        assertEquals(1, map.size)
        val config = map["corelib"]
        assertNotNull(config)
        assertEquals(5, config.schema.actions.size)
        assertEquals(2, config.defaultWitnessCount)
    }

    @Test
    fun loaded_config_validates_without_errors() {
        writeJson("corelib.json", """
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
                  }
                ]
              },
              "defaultWitnessCount": 2
            }
        """.trimIndent())

        val source = FileSocialConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value
        val config = map["corelib"]!!
        val issues = config.validate()
        assertTrue(issues.none { it.severity == SocialSeverity.ERROR },
            "Expected no ERROR, got: $issues")
    }

    @Test
    fun broken_json_is_skipped() {
        writeJson("broken.json", "{ this is not valid json {{{")
        writeJson("good.json", """
            {
              "schema": {
                "actions": [
                  {
                    "id": "help", "name": "Help", "icon": "H",
                    "displayOrder": 1, "requiresTarget": true,
                    "cost": {"deltas": []},
                    "effects": [],
                    "risk": {}
                  }
                ]
              },
              "defaultWitnessCount": 2
            }
        """.trimIndent())

        val source = FileSocialConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value

        // Only good.json should be loaded, broken.json skipped
        assertEquals(1, map.size)
        assertTrue(map.containsKey("good"))
        assertTrue(!map.containsKey("broken"))
    }

    @Test
    fun multiple_files_loaded() {
        writeJson("corelib.json", """
            {
              "schema": {
                "actions": [
                  {
                    "id": "help", "name": "Help", "icon": "H",
                    "displayOrder": 1, "requiresTarget": true,
                    "cost": {"deltas": []},
                    "effects": [],
                    "risk": {}
                  }
                ]
              },
              "defaultWitnessCount": 2
            }
        """.trimIndent())

        writeJson("custom.json", """
            {
              "schema": {
                "actions": [
                  {
                    "id": "lie", "name": "Lie", "icon": "L",
                    "displayOrder": 2, "requiresTarget": true,
                    "cost": {"deltas": []},
                    "effects": [],
                    "risk": {"caughtFlag": "caught_lying", "requiredWitnesses": 2}
                  }
                ]
              },
              "defaultWitnessCount": 3
            }
        """.trimIndent())

        val source = FileSocialConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value

        assertEquals(2, map.size)
        assertEquals(2, map["corelib"]!!.defaultWitnessCount)
        assertEquals(3, map["custom"]!!.defaultWitnessCount)
    }

    @Test
    fun non_json_files_are_ignored() {
        Files.writeString(tempDir.resolve("readme.txt"), "hello")
        Files.writeString(tempDir.resolve("data.json"), """
            {
              "schema": {
                "actions": [
                  {
                    "id": "help", "name": "Help", "icon": "H",
                    "displayOrder": 1, "requiresTarget": true,
                    "cost": {"deltas": []},
                    "effects": [],
                    "risk": {}
                  }
                ]
              },
              "defaultWitnessCount": 2
            }
        """.trimIndent())

        val source = FileSocialConfigSource(tempDir)
        val result = source.load()
        val map = (result as org.oncraft.core.errors.Result.Success<Map<String, SocialConfig>>).value

        assertEquals(1, map.size)
        assertTrue(map.containsKey("data"))
    }
}
