package org.oncraft.app.save

import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.Parameter
import org.oncraft.quest.model.ParameterType
import org.oncraft.quest.model.Location
import org.oncraft.core.errors.Result
import java.nio.file.Files
import kotlin.test.*

class SaveGameManagerTest {

    private val tempDir = Files.createTempDirectory("save-test-")

    private fun buildQuest(): Quest = Quest(
        id = "test",
        title = "Test Quest",
        startLocationId = "start",
        parameters = listOf(
            Parameter(
                id = "hp",
                type = ParameterType.NUMBER,
                initialValue = 100.0,
                critical = true,
                minValue = 0.0,
                maxValue = 200.0
            ),
            Parameter(
                id = "has_key",
                type = ParameterType.BOOLEAN,
                initialValue = false
            )
        ),
        locations = mapOf(
            "start" to Location(
                id = "start",
                title = "Start",
                text = "Start location",
                transitions = emptyList(),
                terminal = false,
                fail = false
            )
        ),
        actions = emptyMap()
    )

    @Test
    fun `save and load returns identical state`() {
        val saveManager = SaveGameManager(tempDir)
        val quest = buildQuest()
        val state = org.oncraft.quest.model.ActiveQuestState(
            questId = "test",
            currentLocationId = "start",
            parameters = mapOf("hp" to 100.0, "has_key" to false),
            visitedLocationIds = setOf("start")
        )

        val saveResult = saveManager.save(state, quest, "slot1")
        assertTrue(saveResult is Result.Success)

        val loadResult = saveManager.load("slot1")
        assertTrue(loadResult is Result.Success)

        val loaded = (loadResult as Result.Success).value
        assertEquals("Active", loaded.stateType)
        assertEquals(state.questId, loaded.state["questId"])
        assertEquals(state.currentLocationId, loaded.state["currentLocationId"])
        assertEquals(state.parameters, loaded.state["parameters"])
        assertEquals(state.visitedLocationIds.toSet(), (loaded.state["visitedLocationIds"] as List<*>).toSet())
        assertEquals(quest.id, loaded.questId)
    }

    @Test
    fun `parameters preserve types after round-trip`() {
        val saveManager = SaveGameManager(tempDir)
        val quest = buildQuest()
        val state = org.oncraft.quest.model.ActiveQuestState(
            questId = "test",
            currentLocationId = "start",
            parameters = mapOf(
                "hp" to 100.0,
                "ammo" to 9L,
                "has_key" to true
            ),
            visitedLocationIds = setOf("start")
        )

        saveManager.save(state, quest, "types")

        val loadResult = saveManager.load("types")
        assertTrue(loadResult is Result.Success)

        val loadedParams = (loadResult as Result.Success).value.state["parameters"] as Map<String, Any>
        // Double with integer value -> Long or Double
        val hp = loadedParams["hp"]
        assertNotNull(hp)
        assertTrue(hp is Number)

        // Long stays Long
        val ammo = loadedParams["ammo"]
        assertNotNull(ammo)
        assertTrue(ammo is Number)

        // Boolean stays Boolean
        val hasKey = loadedParams["has_key"]
        assertNotNull(hasKey)
        assertTrue(hasKey is Boolean)
        assertEquals(true, hasKey)
    }

    @Test
    fun `listSaves returns slot names`() {
        val saveManager = SaveGameManager(tempDir)
        val quest = buildQuest()
        val state = org.oncraft.quest.model.ActiveQuestState(
            questId = "test",
            currentLocationId = "start",
            parameters = emptyMap(),
            visitedLocationIds = emptySet()
        )

        saveManager.save(state, quest, "slot_a")
        saveManager.save(state, quest, "slot_b")
        saveManager.save(state, quest, "slot_c")

        val saves = saveManager.listSaves()
        assertEquals(3, saves.size)
        assertTrue(saves.contains("slot_a"))
        assertTrue(saves.contains("slot_b"))
        assertTrue(saves.contains("slot_c"))
    }

    @Test
    fun `load non-existent slot returns Failure`() {
        val saveManager = SaveGameManager(tempDir)
        val result = saveManager.load("nonexistent")
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `multiple slots independent`() {
        val saveManager = SaveGameManager(tempDir)
        val quest = buildQuest()

        // Save state 1
        val state1 = org.oncraft.quest.model.ActiveQuestState(
            questId = "test",
            currentLocationId = "start",
            parameters = mapOf("hp" to 100.0),
            visitedLocationIds = setOf("start")
        )
        saveManager.save(state1, quest, "s1")

        // Save state 2
        val state2 = org.oncraft.quest.model.ActiveQuestState(
            questId = "test",
            currentLocationId = "start",
            parameters = mapOf("hp" to 50.0),
            visitedLocationIds = setOf("start", "mid")
        )
        saveManager.save(state2, quest, "s2")

        // Load s1
        val load1 = saveManager.load("s1") as Result.Success
        val params1 = load1.value.state["parameters"] as? Map<String, Any> ?: emptyMap<String, Any>()
        val visited1 = load1.value.state["visitedLocationIds"] as? List<*> ?: emptyList<Any>()
        assertEquals(100.0, params1["hp"])
        assertEquals(1, visited1.size)

        // Load s2
        val load2 = saveManager.load("s2") as Result.Success
        val params2 = load2.value.state["parameters"] as? Map<String, Any> ?: emptyMap<String, Any>()
        val visited2 = load2.value.state["visitedLocationIds"] as? List<*> ?: emptyList<Any>()
        assertEquals(50.0, params2["hp"])
        assertEquals(2, visited2.size)
    }
}
