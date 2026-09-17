package org.oncraft.quest.model.validation

import org.oncraft.quest.model.Location
import org.oncraft.quest.model.Parameter
import org.oncraft.quest.model.ParameterType
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.Transition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuestValidatorTest {

    private val validator = QuestValidator()

    private fun buildQuest(
        startLocationId: String = "start",
        parameters: List<Parameter> = emptyList(),
        locations: Map<String, Location> = defaultLocations()
    ): Quest {
        return Quest(
            id = "test",
            title = "Test",
            startLocationId = startLocationId,
            parameters = parameters,
            locations = locations,
            actions = emptyMap()
        )
    }

    private fun defaultLocations(): Map<String, Location> {
        return mapOf(
            "start" to Location(
                id = "start",
                title = "Start",
                text = "Start",
                transitions = listOf(
                    Transition(id = "t1", targetLocationId = "end", text = "Go")
                ),
                terminal = false,
                fail = false
            ),
            "end" to Location(
                id = "end",
                title = "End",
                text = "End",
                transitions = emptyList(),
                terminal = true,
                fail = false
            )
        )
    }

    // --- Valid quest ---

    @Test
    fun `validate valid quest returns empty errors and warnings`() {
        val quest = buildQuest()
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.isEmpty())
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `validate valid quest with parameters returns empty errors and warnings`() {
        val quest = buildQuest(
            parameters = listOf(
                Parameter(id = "hp", type = ParameterType.NUMBER, initialValue = 100.0,
                    critical = true, minValue = 0.0, maxValue = 200.0)
            )
        )
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.isEmpty())
        assertTrue(result.warnings.isEmpty())
    }

    // --- Missing start location ---

    @Test
    fun `validate missing startLocationId returns error`() {
        val quest = buildQuest(startLocationId = "nonexistent")
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.any { it.contains("nonexistent", ignoreCase = true) && it.contains("start location", ignoreCase = true) })
    }

    // --- Duplicate transition id ---

    @Test
    fun `validate duplicate transition id returns error`() {
        val loc = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "dup", targetLocationId = "end", text = "A"),
                Transition(id = "dup", targetLocationId = "end", text = "B")
            ),
            terminal = false
        )
        val quest = buildQuest(locations = mapOf("start" to loc, "end" to defaultLocations()["end"]!!))
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.any { it.contains("duplicate transition") })
    }

    // --- Unknown action ---

    @Test
    fun `validate unknown action returns error`() {
        val loc = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "end", text = "Go", actions = listOf("ghost"))
            ),
            terminal = false
        )
        val quest = buildQuest(locations = mapOf("start" to loc, "end" to defaultLocations()["end"]!!))
        val result = validator.validate(quest, registeredActionIds = setOf("other"))
        assertTrue(result.errors.any { it.contains("ghost") && it.contains("not registered") })
    }

    @Test
    fun `validate registered actions pass`() {
        val loc = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "end", text = "Go", actions = listOf("registered"))
            ),
            terminal = false
        )
        val quest = buildQuest(locations = mapOf("start" to loc, "end" to defaultLocations()["end"]!!))
        val result = validator.validate(quest, registeredActionIds = setOf("registered"))
        assertTrue(result.errors.isEmpty())
    }

    // --- Unreachable location → WARNING (not error) ---

    @Test
    fun `validate unreachable location returns warning`() {
        val unreachable = Location(
            id = "secret",
            title = "Secret",
            text = "Hidden",
            transitions = emptyList(),
            terminal = false
        )
        val start = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "end", text = "Go")
            ),
            terminal = false
        )
        val quest = buildQuest(
            locations = mapOf("start" to start, "end" to defaultLocations()["end"]!!, "secret" to unreachable)
        )
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.isEmpty())
        assertTrue(result.warnings.any { it.contains("secret") && it.contains("unreachable") })
    }

    // --- Dead end location → WARNING (not error) ---

    @Test
    fun `validate dead end location returns warning`() {
        val deadEnd = Location(
            id = "dead",
            title = "Dead End",
            text = "Nowhere to go",
            transitions = emptyList(),
            terminal = false,
            fail = false
        )
        val start = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "dead", text = "Go")
            ),
            terminal = false
        )
        val quest = buildQuest(
            locations = mapOf("start" to start, "dead" to deadEnd)
        )
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.isEmpty())
        assertTrue(result.warnings.any { it.contains("dead") && it.contains("dead end") })
    }

    @Test
    fun `validate terminal location is not a dead end`() {
        val terminal = Location(
            id = "end",
            title = "End",
            text = "Done",
            transitions = emptyList(),
            terminal = true
        )
        val start = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "end", text = "Go")
            ),
            terminal = false
        )
        val quest = buildQuest(
            locations = mapOf("start" to start, "end" to terminal)
        )
        val result = validator.validate(quest, emptySet())
        assertTrue(result.warnings.none { it.contains("end") && it.contains("dead end") })
    }

    @Test
    fun `validate fail location is not a dead end`() {
        val failLoc = Location(
            id = "fail",
            title = "Fail",
            text = "Failed",
            transitions = emptyList(),
            terminal = false,
            fail = true
        )
        val start = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "fail", text = "Go")
            ),
            terminal = false
        )
        val quest = buildQuest(
            locations = mapOf("start" to start, "fail" to failLoc)
        )
        val result = validator.validate(quest, emptySet())
        assertTrue(result.warnings.none { it.contains("fail") && it.contains("dead end") })
    }

    // --- Critical parameter without bounds ---

    @Test
    fun `validate critical parameter without bounds returns error`() {
        val param = Parameter(
            id = "hp",
            type = ParameterType.NUMBER,
            initialValue = 100.0,
            critical = true,
            minValue = null,
            maxValue = null
        )
        val quest = buildQuest(parameters = listOf(param))
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.any { it.contains("critical") && it.contains("hp") })
    }

    @Test
    fun `validate critical parameter with bounds passes`() {
        val param = Parameter(
            id = "hp",
            type = ParameterType.NUMBER,
            initialValue = 100.0,
            critical = true,
            minValue = 0.0,
            maxValue = 200.0
        )
        val quest = buildQuest(parameters = listOf(param))
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.none { it.contains("critical") })
    }

    // --- Too many parameters ---

    @Test
    fun `validate too many parameters returns error`() {
        val params = (1..97).map { i ->
            Parameter(id = "p$i", type = ParameterType.NUMBER, initialValue = i.toDouble())
        }
        val quest = buildQuest(parameters = params)
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.any { it.contains("Too many parameters") })
    }

    @Test
    fun `validate MAX_PARAMETERS boundary passes`() {
        val params = (1..96).map { i ->
            Parameter(id = "p$i", type = ParameterType.NUMBER, initialValue = i.toDouble())
        }
        val quest = buildQuest(parameters = params)
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.none { it.contains("Too many parameters") })
    }

    // --- Location id mismatch ---

    @Test
    fun `validate location key mismatch returns error`() {
        val loc = Location(
            id = "mismatch",
            title = "Mismatch",
            text = "Mismatch",
            transitions = emptyList(),
            terminal = true
        )
        val quest = buildQuest(
            locations = mapOf("wrong_key" to loc)
        )
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.any { it.contains("key") && it.contains("mismatch") })
    }

    // --- Transition target does not exist ---

    @Test
    fun `validate transition to unknown location returns error`() {
        val loc = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = listOf(
                Transition(id = "t1", targetLocationId = "nonexistent", text = "Go")
            ),
            terminal = false
        )
        val quest = buildQuest(locations = mapOf("start" to loc))
        val result = validator.validate(quest, emptySet())
        assertTrue(result.errors.any { it.contains("nonexistent") })
    }

    // --- onEnterActions validation ---

    @Test
    fun `validate unknown onEnterAction returns error`() {
        val loc = Location(
            id = "start",
            title = "Start",
            text = "Start",
            transitions = emptyList(),
            onEnterActions = listOf("phantom_action"),
            terminal = true
        )
        val quest = buildQuest(locations = mapOf("start" to loc))
        val result = validator.validate(quest, registeredActionIds = setOf("other"))
        assertTrue(result.errors.any { it.contains("phantom_action") })
    }
}
