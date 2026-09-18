package org.oncraft.mission.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MissionSerializationTest {

    private val mapper: ObjectMapper = ObjectMapper().registerModule(kotlinModule())

    @Test
    fun mission_roundtrip() {
        val mission = Mission(
            id = "delivery_1",
            title = "Cargo Delivery",
            description = "Deliver cargo to station",
            giverSystemId = "alpha_centauri",
            giverPlanetId = "alpha_cen_ii",
            giverFacilityId = "station_1",
            objectives = listOf(
                MissionObjective.VisitSystem("o1", "Visit system", "beta_centauri")
            ),
            reward = MissionReward(credits = 500L),
            returnToGiver = true
        )
        val json = mapper.writeValueAsString(mission)
        val decoded = mapper.readValue(json, Mission::class.java)
        assertEquals(mission.id, decoded.id)
        assertEquals(mission.title, decoded.title)
        assertEquals(mission.objectives.size, decoded.objectives.size)
    }

    @Test
    fun visit_system_roundtrip() {
        val obj = MissionObjective.VisitSystem("o1", "Visit system", "sys1")
        val json = mapper.writeValueAsString(obj)
        assertTrue(json.contains("\"kind\":\"visit_system\""))
        val decoded = mapper.readValue(json, MissionObjective.VisitSystem::class.java)
        assertEquals("sys1", decoded.systemId)
    }

    @Test
    fun complete_quest_roundtrip() {
        val obj = MissionObjective.CompleteQuest("o1", "Do quest", "qm_test")
        val json = mapper.writeValueAsString(obj)
        assertTrue(json.contains("\"kind\":\"complete_quest\""))
        val decoded = mapper.readValue(json, MissionObjective.CompleteQuest::class.java)
        assertEquals("qm_test", decoded.questId)
    }

    @Test
    fun complete_quest_chain_roundtrip() {
        val obj = MissionObjective.CompleteQuestChain("o1", "Chain", listOf("qm1", "qm2"))
        val json = mapper.writeValueAsString(obj)
        assertTrue(json.contains("\"kind\":\"complete_quest_chain\""))
        val decoded = mapper.readValue(json, MissionObjective.CompleteQuestChain::class.java)
        assertEquals(2, decoded.questIds.size)
    }

    @Test
    fun has_item_roundtrip() {
        val prereq = MissionPrerequisite.HasItem("iron_ore", 10)
        val json = mapper.writeValueAsString(prereq)
        assertTrue(json.contains("\"kind\":\"has_item\""))
        val decoded = mapper.readValue(json, MissionPrerequisite.HasItem::class.java)
        assertEquals("iron_ore", decoded.templateId)
        assertEquals(10, decoded.count)
    }

    @Test
    fun completed_mission_roundtrip() {
        val prereq = MissionPrerequisite.CompletedMission("delivery_1")
        val json = mapper.writeValueAsString(prereq)
        assertTrue(json.contains("\"kind\":\"completed_mission\""))
        val decoded = mapper.readValue(json, MissionPrerequisite.CompletedMission::class.java)
        assertEquals("delivery_1", decoded.missionId)
    }

    @Test
    fun mission_log_roundtrip_with_active() {
        val mission = Mission(id = "m1", title = "Test", objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1")
        ))
        val active = MissionState.Active(mission)
        val log = MissionLog.EMPTY.withActive(active)
        val json = mapper.writeValueAsString(log)
        assertTrue(json.contains("\"status\":\"active\""))
        val decoded = mapper.readValue(json, MissionLog::class.java)
        assertEquals(1, decoded.activeCount)
        assertEquals("m1", decoded.active[0].mission.id)
    }

    @Test
    fun json_excludes_computed_properties() {
        val mission = Mission(
            id = "m1",
            title = "Test",
            objectives = listOf(
                MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        )
        val active = MissionState.Active(mission)
        val json = mapper.writeValueAsString(active)
        assertFalse(json.contains("progressPercent"))
        assertFalse(json.contains("nextObjective"))
        assertFalse(json.contains("allObjectivesDone"))
    }
}
