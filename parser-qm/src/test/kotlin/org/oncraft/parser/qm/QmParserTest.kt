package org.oncraft.parser.qm

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.ParameterType
import org.oncraft.quest.model.validation.QuestValidator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QmParserTest {

    private fun readResource(name: String): String =
        javaClass.getResourceAsStream("/$name")
            .use { it?.readBytes()?.decodeToString() ?: "" }

    // --- QmParser tests ---

    @Test
    fun `parseJson valid_quest returns Success`() {
        val json = readResource("valid_quest.qm")

        val result = QmParser.parseJson(json)

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        assertEquals("test_qm", quest.id)
        assertEquals("Test QM", quest.title)
        assertEquals("start", quest.startLocationId)
        assertEquals(3, quest.locations.size)
        assertEquals(1, quest.parameters.size)
        assertEquals("dec_hp", quest.actions.keys.first())
    }

    @Test
    fun `parseFile valid_quest returns Success`() {
        val path = javaClass.getResource("/valid_quest.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found: /valid_quest.qm")
        val result = QmParser.parseFile(path)

        assertTrue(result is Result.Success)
        val quest = (result as Result.Success).value
        assertEquals("test_qm", quest.id)
    }

    @Test
    fun `parseJson invalid JSON returns Failure`() {
        val result = QmParser.parseJson("{ this is not valid json !!! }")

        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ParseError)
    }

    // --- ParameterType mapping tests ---

    @Test
    fun `parseJson NUMBER parameter type maps correctly`() {
        val json = """
        {
          "id": "p1", "title": "P1", "startLocationId": "s",
          "parameters": [
            { "id": "hp", "type": "NUMBER", "initialValue": 100.0 }
          ],
          "locations": {
            "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
          },
          "actions": {}
        }
        """.trimIndent()

        val result = QmParser.parseJson(json)
        assertTrue(result is Result.Success)
        val param = (result as Result.Success).value.parameters[0]
        assertEquals(ParameterType.NUMBER, param.type)
    }

    @Test
    fun `parseJson STRING parameter type maps correctly`() {
        val json = """
        {
          "id": "p1", "title": "P1", "startLocationId": "s",
          "parameters": [
            { "id": "name", "type": "STRING", "initialValue": "hero" }
          ],
          "locations": {
            "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
          },
          "actions": {}
        }
        """.trimIndent()

        val result = QmParser.parseJson(json)
        assertTrue(result is Result.Success)
        val param = (result as Result.Success).value.parameters[0]
        assertEquals(ParameterType.STRING, param.type)
    }

    @Test
    fun `parseJson BOOLEAN parameter type maps correctly`() {
        val json = """
        {
          "id": "p1", "title": "P1", "startLocationId": "s",
          "parameters": [
            { "id": "alive", "type": "BOOLEAN", "initialValue": true }
          ],
          "locations": {
            "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
          },
          "actions": {}
        }
        """.trimIndent()

        val result = QmParser.parseJson(json)
        assertTrue(result is Result.Success)
        val param = (result as Result.Success).value.parameters[0]
        assertEquals(ParameterType.BOOLEAN, param.type)
    }

    // --- Error cases ---

    @Test
    fun `parseJson initialValue type mismatch returns Failure`() {
        val json = """
        {
          "id": "p1", "title": "P1", "startLocationId": "s",
          "parameters": [
            { "id": "hp", "type": "NUMBER", "initialValue": "not_a_number" }
          ],
          "locations": {
            "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
          },
          "actions": {}
        }
        """.trimIndent()

        val result = QmParser.parseJson(json)
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `parseJson unknown ParameterType returns Failure`() {
        val json = """
        {
          "id": "p1", "title": "P1", "startLocationId": "s",
          "parameters": [
            { "id": "hp", "type": "INTEGER", "initialValue": 100 }
          ],
          "locations": {
            "s": { "id": "s", "title": "S", "text": "Start", "transitions": [], "onEnterActions": [], "terminal": true }
          },
          "actions": {}
        }
        """.trimIndent()

        val result = QmParser.parseJson(json)
        assertTrue(result is Result.Failure)
    }

    // --- QmQuestSource tests ---

    @Test
    fun `QmQuestSource loadWithoutFileName returns Failure`() = runBlocking {
        val path = javaClass.getResource("/valid_quest.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found")
        val source = QmQuestSource(path.parent)
        val result = source.load()
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `QmQuestSource loadValidQuest returns Success`() = runBlocking {
        val path = javaClass.getResource("/valid_quest.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found")
        val source = QmQuestSource(path.parent)
        val result = source.load("valid_quest.qm")
        assertTrue(result is Result.Success)
        assertEquals("test_qm", (result as Result.Success).value.id)
    }

    @Test
    fun `QmQuestSource loadInvalidMissingStart returns ValidationError`() = runBlocking {
        val path = javaClass.getResource("/invalid_missing_start.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found")
        val source = QmQuestSource(path.parent)
        val result = source.load("invalid_missing_start.qm")
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ValidationError)
    }

    @Test
    fun `QmQuestSource loadInvalidUnknownAction returns ValidationError`() = runBlocking {
        val path = javaClass.getResource("/invalid_unknown_action.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found")
        // Register an empty set — QuestValidator skips action check when empty.
        // Instead, register a dummy action so ghost_action is truly unknown.
        val source = QmQuestSource(path.parent, registeredActionIds = setOf("dummy"))
        val result = source.load("invalid_unknown_action.qm")
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ValidationError)
    }

    @Test
    fun `QmQuestSource loadWithRegisteredActions_stillFailsForGhostAction`() = runBlocking {
        val path = javaClass.getResource("/invalid_unknown_action.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found")
        val source = QmQuestSource(
            path.parent,
            registeredActionIds = setOf("dec_hp")
        )
        val result = source.load("invalid_unknown_action.qm")
        // ghost_action is still not registered, so it should fail
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `QmQuestSource loadNonExistentFile returns ParseError`() = runBlocking {
        val path = javaClass.getResource("/valid_quest.qm")?.toURI()?.let { java.nio.file.Path.of(it) }
            ?: throw IllegalStateException("Resource not found")
        val source = QmQuestSource(path.parent)
        val result = source.load("does_not_exist.qm")
        assertTrue(result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(error is OnCraftError.ParseError)
    }
}
