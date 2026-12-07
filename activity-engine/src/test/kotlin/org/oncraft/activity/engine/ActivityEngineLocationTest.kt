package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import org.oncraft.event.model.LandingCompletedEvent
import org.oncraft.event.model.PlanetLandedEvent
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ActivityEngineLocationTest {

    @Test
    fun `canonical planet landing advances VISIT exactly once without another landing event`() {
        val engine = ActivityEngine(registry)
        val started = engine.start(ACTIVITY_ID, ActivityState.EMPTY, currentTick = 0)

        val first = engine.progress(planetLanding("first"), started, 1, PLAYER_ID)

        assertEquals("after", first.newState.active.getValue(ACTIVITY_ID).currentStepId)
        assertEquals(1, first.publishedEvents.size)
        assertTrue(first.publishedEvents.none { it is PlanetLandedEvent || it is LandingCompletedEvent })

        val repeated = engine.progress(planetLanding("second"), first.newState, 2, PLAYER_ID)
        assertEquals(first.newState, repeated.newState)
        assertTrue(repeated.publishedEvents.isEmpty())
    }

    @Test
    fun `legacy landing still advances VISIT exactly once`() {
        val engine = ActivityEngine(registry)
        val started = engine.start(ACTIVITY_ID, ActivityState.EMPTY, currentTick = 0)

        val first = engine.progress(legacyLanding("first"), started, 1, PLAYER_ID)

        assertEquals("after", first.newState.active.getValue(ACTIVITY_ID).currentStepId)
        assertEquals(1, first.publishedEvents.size)
        val repeated = engine.progress(legacyLanding("second"), first.newState, 2, PLAYER_ID)
        assertEquals(first.newState, repeated.newState)
        assertTrue(repeated.publishedEvents.isEmpty())
    }

    private fun planetLanding(id: String) = PlanetLandedEvent(
        eventId = id,
        timestampMs = 1,
        systemId = SYSTEM_ID,
        planetId = PLANET_ID,
        planetName = "Earth",
    )

    private fun legacyLanding(id: String) = LandingCompletedEvent(
        eventId = id,
        timestampMs = 1,
        playerId = PLAYER_ID,
        planetId = PLANET_ID,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val SYSTEM_ID = "sol"
        const val PLANET_ID = "earth"
        const val ACTIVITY_ID = "visit-earth"

        val registry = ActivityRegistry().apply {
            register(
                Activity(
                    id = ACTIVITY_ID,
                    kind = ActivityKind.WORK,
                    title = "Visit Earth",
                    source = ActivitySource.STATION,
                    steps = listOf(
                        Step(
                            id = "visit",
                            condition = Condition(type = ConditionType.VISIT, planetId = PLANET_ID),
                            nextStepId = "after",
                        ),
                        Step(id = "after", condition = Condition(type = ConditionType.CHOICE)),
                    ),
                ),
            )
        }
    }
}
