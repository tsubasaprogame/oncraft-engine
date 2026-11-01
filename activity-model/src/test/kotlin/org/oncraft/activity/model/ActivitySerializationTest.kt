package org.oncraft.activity.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * TD-21: round-trip Jackson для Activity.
 * Проверяет, что data class + enum сериализуются/десериализуются
 * без потерь.
 */
class ActivitySerializationTest {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `Activity round-trip - simple kill activity`() {
        val original = Activity(
            id = "bounty_pirate_1",
            kind = ActivityKind.WORK,
            title = "Bounty: Pirate",
            description = "Kill 3 pirates.",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(
                        type = ConditionType.KILL,
                        factionId = "pirates",
                        count = 3,
                    ),
                    onComplete = listOf(
                        Action(type = ActionType.GIVE_CREDITS, amount = 500),
                    ),
                ),
            ),
            reward = Reward(credits = 500),
            source = ActivitySource.STATION,
            repeatable = true,
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, Activity::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun `Activity round-trip - story with choices`() {
        val original = Activity(
            id = "shadow_over_jupiter",
            kind = ActivityKind.STORY,
            title = "Shadow over Jupiter",
            steps = listOf(
                Step(
                    id = "start",
                    condition = Condition(
                        type = ConditionType.TALK_TO,
                        npcId = "barkeeper",
                    ),
                    choices = listOf(
                        Choice(id = "c1", text = "Accept", nextStepId = "fight"),
                        Choice(id = "c2", text = "Decline", nextStepId = "end"),
                    ),
                ),
                Step(
                    id = "fight",
                    condition = Condition(
                        type = ConditionType.KILL,
                        factionId = "pirates",
                        count = 5,
                    ),
                    nextStepId = "end",
                ),
                Step(
                    id = "end",
                    condition = Condition(type = ConditionType.WAIT, ticks = 0),
                ),
            ),
            reward = Reward(
                credits = 1000,
                items = listOf(ItemReward(itemId = "laser_mk1", count = 1)),
                reputation = mapOf("traders" to 10),
            ),
            source = ActivitySource.DIALOGUE,
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, Activity::class.java)

        assertEquals(original, restored)
        assertEquals(2, restored.steps[0].choices.size)
        assertEquals("fight", restored.steps[0].choices[0].nextStepId)
    }

    @Test
    fun `ActivityState round-trip`() {
        val original = ActivityState(
            active = mapOf(
                "shadow_over_jupiter" to ActiveActivity(
                    activityId = "shadow_over_jupiter",
                    currentStepId = "fight",
                    progress = 2,
                    startedAtTick = 100L,
                ),
            ),
            completed = setOf("tutorial_intro"),
            version = 5L,
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ActivityState::class.java)

        assertEquals(original, restored)
    }
}
