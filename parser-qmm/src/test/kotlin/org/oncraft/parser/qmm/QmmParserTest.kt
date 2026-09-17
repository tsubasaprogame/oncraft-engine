package org.oncraft.parser.qmm

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QmmParserTest {

    private fun readResource(name: String): String =
        javaClass.getResourceAsStream("/$name")
            .use { it?.readBytes()?.decodeToString() ?: "" }

    private fun getResourcePath(name: String): Path =
        javaClass.getResource("/$name")?.toURI()?.let { Path.of(it) }
            ?: throw IllegalStateException("Resource not found: $name")

    // --- QmmParser tests ---

    @Test
    fun `parseJson valid_quest returns Success`() {
        val json = readResource("valid_quest.qmm")

        val result = QmmParser.parseJson(json)

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        assertEquals("test_qmm", quest.id)
        assertEquals("Test QMM", quest.title)
        assertEquals("start", quest.startLocationId)
        assertEquals(3, quest.locations.size)
    }

    @Test
    fun `parseFile valid_quest returns Success`() {
        val path = getResourcePath("valid_quest.qmm")
        val result = QmmParser.parseFile(path)

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        assertEquals("test_qmm", quest.id)
    }

    @Test
    fun `parseJsonFormatNotQmm returns Failure`() {
        val json = """
        {
          "format": "qm",
          "formatVersion": 1,
          "quest": {
            "id": "x", "title": "X", "startLocationId": "s",
            "parameters": [],
            "locations": {
              "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
            },
            "actions": {}
          }
        }
        """.trimIndent()

        val result = QmmParser.parseJson(json)
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ParseError)
        assertTrue(error.message!!.contains("qmm"))
    }

    @Test
    fun `parseJsonFormatVersionNot1 returns Failure`() {
        val json = """
        {
          "format": "qmm",
          "formatVersion": 2,
          "quest": {
            "id": "x", "title": "X", "startLocationId": "s",
            "parameters": [],
            "locations": {
              "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
            },
            "actions": {}
          }
        }
        """.trimIndent()

        val result = QmmParser.parseJson(json)
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ParseError)
        assertTrue(error.message!!.contains("formatVersion"))
    }

    @Test
    fun `parseJsonMissingQuestField returns Failure`() {
        val json = """
        {
          "format": "qmm",
          "formatVersion": 1,
          "meta": {}
        }
        """.trimIndent()

        val result = QmmParser.parseJson(json)
        assertTrue(result is Result.Failure)
    }

    // --- Localization tests ---

    @Test
    fun `parseJsonLocalizedQuestWithLanguageEn appliesLocalization`() {
        val json = readResource("valid_quest_localized.qmm")

        val result = QmmParser.parseJson(json, "en")

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        val startLoc = quest.locations["start"]
        val endLoc = quest.locations["end"]

        assertEquals("Welcome, traveler", startLoc?.text)
        assertEquals("You have arrived", endLoc?.text)

        val transition = startLoc?.transitions?.firstOrNull()
        assertEquals("Go forward", transition?.text)
    }

    @Test
    fun `parseJsonLocalizedQuestWithLanguageRu appliesLocalization`() {
        val json = readResource("valid_quest_localized.qmm")

        val result = QmmParser.parseJson(json, "ru")

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        val startLoc = quest.locations["start"]
        val endLoc = quest.locations["end"]

        assertEquals("Добро пожаловать, путник", startLoc?.text)
        assertEquals("Ты добрался", endLoc?.text)

        val transition = startLoc?.transitions?.firstOrNull()
        assertEquals("Иди вперёд", transition?.text)
    }

    @Test
    fun `parseJsonLocalizedQuestUnknownLanguageFallbackToEn`() {
        val json = readResource("valid_quest_localized.qmm")

        val result = QmmParser.parseJson(json, "de")

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        val startLoc = quest.locations["start"]

        // Falls back to English
        assertEquals("Welcome, traveler", startLoc?.text)
    }

    @Test
    fun `parseJsonNoLocalizationKeysLeavesTextUnchanged`() {
        val json = readResource("valid_quest.qmm")

        val result = QmmParser.parseJson(json, "en")

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        val startLoc = quest.locations["start"]

        // No localization keys, text stays as-is
        assertEquals("Begin", startLoc?.text)
    }

    // --- QmmQuestSource tests ---

    @Test
    fun `QmmQuestSource loadWithoutFileName returns Failure`() = runBlocking {
        val path = getResourcePath("valid_quest.qmm")
        val source = QmmQuestSource(path.parent)
        val result = source.load()
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `QmmQuestSource loadValidQuest returns Success`() = runBlocking {
        val path = getResourcePath("valid_quest.qmm")
        val source = QmmQuestSource(path.parent)
        val result = source.load("valid_quest.qmm")
        assertTrue(result is Result.Success)
        assertEquals("test_qmm", (result as Result.Success).value.id)
    }

    @Test
    fun `QmmQuestSource loadLocalizedQuestWithLanguageRu appliesLocalization`() = runBlocking {
        val path = getResourcePath("valid_quest_localized.qmm")
        val source = QmmQuestSource(path.parent, language = "ru")
        val result = source.load("valid_quest_localized.qmm")
        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        val startLoc = quest.locations["start"]
        assertEquals("Добро пожаловать, путник", startLoc?.text)
    }

    @Test
    fun `QmmQuestSource loadNonExistentFile returns ParseError`() = runBlocking {
        val path = getResourcePath("valid_quest.qmm")
        val source = QmmQuestSource(path.parent)
        val result = source.load("does_not_exist.qmm")
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ParseError)
    }
}
