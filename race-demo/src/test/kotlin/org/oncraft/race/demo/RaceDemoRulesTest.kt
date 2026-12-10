package org.oncraft.race.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.race.rules.RacePhase
import org.oncraft.race.rules.RaceRulesConfig
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RaceDemoRulesTest {

    @Test
    fun `countdown gates player input until the session starts racing`() {
        assumeJolt()
        RaceDemoSimulation(
            rulesConfig = RaceRulesConfig(lapCount = 1, checkpointCount = 4, countdownTicks = 30),
        ).use { simulation ->
            val start = simulation.currentRaceSnapshot().carTransform.position
            assertTrue(
                simulation.handleCommand(
                    RenderCommand(
                        commandId = "throttle-through-countdown",
                        kind = RenderCommandKind.SET_VEHICLE_INPUT,
                        throttle = 1.0,
                    ),
                ).accepted,
            )

            repeat(10) { simulation.stepTick() }
            assertEquals(RacePhase.COUNTDOWN, simulation.racePhase)
            assertEquals(1f, simulation.currentInput.throttle, "desired input is retained")
            assertEquals(0f, simulation.appliedInput.throttle, "countdown must force IDLE")
            val early = simulation.currentRaceSnapshot()
            assertTrue(
                early.forwardSpeed < 0.5f,
                "forward speed during countdown=${early.forwardSpeed}",
            )
            assertTrue(
                (early.carTransform.position - start).length() < 0.5f,
                "car moved during countdown: $start -> ${early.carTransform.position}",
            )

            repeat(25) { simulation.stepTick() }
            assertEquals(RacePhase.RACING, simulation.racePhase)

            repeat(60) { simulation.stepTick() }
            val later = simulation.currentRaceSnapshot()
            assertTrue(
                later.carTransform.position.z > start.z + 1f,
                "throttle should apply after countdown: $start -> ${later.carTransform.position}",
            )
            assertTrue(later.speed > 1f, "speed after countdown=${later.speed}")
        }
    }

    @Test
    fun `one bot makes forward progress and advances checkpoints`() {
        assumeJolt()
        RaceDemoSimulation(
            botCount = 1,
            rulesConfig = RaceRulesConfig(lapCount = 1, checkpointCount = 4, countdownTicks = 0),
        ).use { simulation ->
            val botId = simulation.botIds.single()
            val start = simulation.botRaceSnapshots().getValue(botId).carTransform.position

            repeat(900) { simulation.stepTick() }

            val bot = simulation.botRaceSnapshots().getValue(botId)
            val travelled = (bot.carTransform.position - start).length()
            assertTrue(travelled > 5f, "bot travelled only $travelled m")
            assertTrue(
                bot.nextCheckpointIndex > 0 || bot.lapsCompleted > 0,
                "bot did not advance a checkpoint: next=${bot.nextCheckpointIndex} laps=${bot.lapsCompleted}",
            )
            assertTrue(simulation.racePhase == RacePhase.RACING || simulation.racePhase == RacePhase.FINISHED)
        }
    }

    @Test
    fun `bots add stable distinct entities while zero bots keeps one car`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            val cars = simulation.initialSnapshot().entities.filter { it.layer == "car" }
            assertEquals(listOf(RaceScene.CAR_ID), cars.map { it.id })
        }

        RaceDemoSimulation(botCount = 2).use { simulation ->
            val entities = simulation.initialSnapshot().entities
            val cars = entities.filter { it.layer == "car" }
            assertEquals(listOf(RaceScene.CAR_ID, "bot-1", "bot-2"), cars.map { it.id })
            assertEquals(3, cars.map { it.baseColor }.distinct().size, "cars must have distinct colours")
            assertEquals(entities.size, entities.map { it.id }.distinct().size)
            assertTrue(simulation.botIds == listOf("bot-1", "bot-2"))
        }
    }

    @Test
    fun `invalid bot counts are rejected`() {
        assumeJolt()
        assertFailsWith<IllegalArgumentException> {
            RaceDemoSimulation(botCount = RaceDemoSimulation.MAX_BOTS + 1)
        }
        assertFailsWith<IllegalArgumentException> {
            RaceDemoSimulation(botCount = -1)
        }
    }

    @Test
    fun `rules config must match the track checkpoint count`() {
        assumeJolt()
        assertFailsWith<IllegalArgumentException> {
            RaceDemoSimulation(
                rulesConfig = RaceRulesConfig(lapCount = 1, checkpointCount = 2),
            )
        }
    }

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }
}
