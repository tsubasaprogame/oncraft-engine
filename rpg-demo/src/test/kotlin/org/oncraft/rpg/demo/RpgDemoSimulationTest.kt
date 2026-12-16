package org.oncraft.rpg.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderRpgPhase
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RpgDemoSimulationTest {
    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    private fun command(
        id: String,
        moveX: Double? = null,
        moveZ: Double? = null,
        lookYaw: Double? = null,
        lookPitch: Double? = null,
        attack: Boolean? = null,
        cast: Boolean? = null,
        interact: Boolean? = null,
        reset: Boolean? = null,
    ): RenderCommand = RenderCommand(
        schemaVersion = RENDER_SCHEMA_VERSION,
        commandId = id,
        kind = RenderCommandKind.SET_RPG_INPUT,
        moveX = moveX,
        moveZ = moveZ,
        lookYawDelta = lookYaw,
        lookPitchDelta = lookPitch,
        attack = attack,
        cast = cast,
        interact = interact,
        reset = reset,
    )

    @Test
    fun `initial snapshot is first person with original world geometry and hud`() {
        assumeJolt()

        RpgDemoSimulation().use { simulation ->
            val snapshot = simulation.initialSnapshot()
            assertEquals("rpg-demo", snapshot.systemId)
            assertEquals(RenderCameraMode.FIRST_PERSON, snapshot.camera?.mode)
            assertNotNull(snapshot.camera?.eyePosition)
            assertTrue(snapshot.entities.any { it.id == "keep-floor" })
            assertTrue(snapshot.entities.any { it.id == "postern-door" })
            assertTrue(snapshot.entities.any { it.id == "city-wall-left" })
            assertTrue(snapshot.entities.any { it.id == "road-slab-0" })
            val hud = assertNotNull(snapshot.rpgHud)
            assertEquals(RenderRpgPhase.EXPLORING, hud.phase)
            assertEquals(1, hud.questStep)
            assertEquals(RpgLayout.QUEST_STEP_COUNT, hud.questStepCount)
            assertEquals("Cinderwatch Keep", hud.locationName)
            assertEquals(100, hud.health)
            assertEquals(60, hud.magicka)
            assertEquals(100, hud.stamina)
            assertEquals(0.0, hud.compassHeading, 1e-3)
            assertEquals(0.0, hud.objectiveBearing, 1e-3)
            assertEquals(31.0, hud.objectiveDistance, 0.25)
            assertEquals("Cinderwatch Keep", hud.bannerTitle)
            assertTrue(hud.bannerTicksRemaining > 0L)
        }
    }

    @Test
    fun `held forward input moves the player until the locked postern`() {
        assumeJolt()

        RpgDemoSimulation().use { simulation ->
            val start = simulation.currentSnapshot().playerPosition
            assertTrue(simulation.handleCommand(command("rpg-move", moveZ = 1.0)).accepted)
            repeat(480) { simulation.stepTick() }
            val blocked = simulation.currentSnapshot().playerPosition
            assertTrue(blocked.z > start.z + 25f, "expected travel toward postern, got $blocked")
            assertTrue(blocked.z < RpgLayout.POSTERN_Z, "postern door should stop the player")
            assertEquals(
                "Open the rusted postern",
                simulation.currentSnapshot().interactionPrompt,
            )

            simulation.handleCommand(command("rpg-interact", interact = true))
            simulation.stepTick()
            val opened = simulation.currentSnapshot()
            assertTrue(opened.posternOpen)
            assertEquals(2, opened.questStep)
            assertEquals(RenderRpgPhase.EXPLORING, opened.phase)
            val render = assertNotNull(simulation.lastRenderSnapshot())
            assertFalse(render.entities.any { it.id == "postern-door" })
            assertEquals("The Postern Yields", render.rpgHud?.bannerTitle)

            simulation.handleCommand(command("rpg-through", moveZ = 1.0, interact = false))
            repeat(60) { simulation.stepTick() }
            val outside = simulation.currentSnapshot()
            assertTrue(outside.playerPosition.z > RpgLayout.POSTERN_Z + 1f, "got ${outside.playerPosition}")
            assertEquals("Cinderwatch Road", outside.locationName)
        }
    }

    @Test
    fun `look deltas are one-shot impulses`() {
        assumeJolt()

        RpgDemoSimulation().use { simulation ->
            simulation.handleCommand(command("rpg-look", lookYaw = 100.0, lookPitch = 40.0))
            simulation.stepTick()
            val first = simulation.currentSnapshot().camera
            simulation.stepTick()
            val second = simulation.currentSnapshot().camera

            assertEquals(0.25f, first.yaw, 1e-4f)
            assertEquals(0.1f, first.pitch, 1e-4f)
            assertEquals(first.yaw, second.yaw, 1e-6f)
            assertEquals(first.pitch, second.pitch, 1e-6f)
        }
    }

    @Test
    fun `rejects wrong schema kind and non-finite input`() {
        assumeJolt()

        RpgDemoSimulation().use { simulation ->
            val wrongSchema = simulation.handleCommand(
                command("bad-schema").copy(schemaVersion = 99),
            )
            assertEquals("INCOMPATIBLE_SCHEMA", wrongSchema.code)

            val wrongKind = simulation.handleCommand(
                RenderCommand(commandId = "bad-kind", kind = RenderCommandKind.START_TURN),
            )
            assertEquals("UNSUPPORTED_COMMAND", wrongKind.code)

            val nonFinite = simulation.handleCommand(
                command("bad-input", moveX = Double.NaN),
            )
            assertEquals("INVALID_INPUT", nonFinite.code)
        }
    }

    @Test
    fun `spell cast spends magicka and spawns a render bolt`() {
        assumeJolt()

        RpgDemoSimulation().use { simulation ->
            simulation.handleCommand(command("rpg-cast", cast = true))
            simulation.stepTick()
            val state = simulation.currentSnapshot()
            assertTrue(state.magicka < RpgWorld.MAX_MAGICKA)
            assertTrue(state.spellBolts.isNotEmpty(), "expected a spell bolt in flight")
            assertTrue(state.spellFlash > 0.0)
            val render = assertNotNull(simulation.lastRenderSnapshot())
            assertTrue(render.rpgHud!!.spellFlash > 0.0)
            assertTrue(render.entities.any { it.layer == "spell" })
        }
    }

    @Test
    fun `sword kills a raider during the ambush encounter`() {
        assumeJolt()

        RpgWorld().use { world ->
            val simulation = RpgDemoSimulation(world)
            world.debugOpenPostern()
            world.debugTeleport(RpgLayout.roadCenterX(RpgLayout.AMBUSH_TRIGGER_Z), RpgLayout.AMBUSH_TRIGGER_Z)
            simulation.stepTick()
            val ambush = simulation.currentSnapshot()
            assertEquals(3, ambush.questStep)
            assertEquals(RenderRpgPhase.COMBAT, ambush.phase)
            assertTrue(ambush.enemies.all { it.alerted })

            val raider = ambush.enemies.first { it.id == "raider-1" }
            world.debugTeleport(raider.position.x, raider.position.z - 3.0f)
            simulation.handleCommand(command("rpg-sword", attack = true))
            repeat(30) { simulation.stepTick() }
            val after = simulation.currentSnapshot()
            val damaged = after.enemies.first { it.id == "raider-1" }
            assertFalse(damaged.alive, "raider should be defeated by two sword swings")
            assertEquals(0, damaged.health)
            assertTrue(after.stamina < RpgWorld.MAX_STAMINA, "sword swings spend stamina")
            val render = assertNotNull(simulation.lastRenderSnapshot())
            assertTrue(render.entities.any { it.id == "raider-1-slain" || it.layer == "corpse" })
        }
    }

    @Test
    fun `quest advances through ambush cleared and opens the city gate`() {
        assumeJolt()

        RpgWorld().use { world ->
            val simulation = RpgDemoSimulation(world)
            world.debugOpenPostern()
            world.debugTeleport(RpgLayout.roadCenterX(RpgLayout.AMBUSH_TRIGGER_Z), RpgLayout.AMBUSH_TRIGGER_Z)
            simulation.stepTick()
            assertEquals(3, simulation.currentSnapshot().questStep)

            world.debugDefeatAllEnemies()
            simulation.stepTick()
            val cleared = simulation.currentSnapshot()
            assertEquals(4, cleared.questStep)
            assertEquals(RenderRpgPhase.EXPLORING, cleared.phase)
            assertEquals("Road Cleared", cleared.bannerTitle)
            assertTrue(cleared.questObjective.contains("Alderwatch"))

            world.debugTeleport(0f, RpgLayout.GATE_INTERACT_Z)
            simulation.stepTick()
            assertEquals("Enter Alderwatch", simulation.currentSnapshot().interactionPrompt)

            simulation.handleCommand(command("rpg-enter", interact = true))
            simulation.stepTick()
            val entered = simulation.currentSnapshot()
            assertTrue(entered.gateOpen)
            assertEquals(5, entered.questStep)
            assertEquals(RenderRpgPhase.COMPLETE, entered.phase)
            assertEquals("Alderwatch", entered.bannerTitle)
            val render = assertNotNull(simulation.lastRenderSnapshot())
            assertEquals(RenderRpgPhase.COMPLETE, render.rpgHud?.phase)
            assertTrue(render.entities.any { it.id == "gate-open-l" || it.id == "gate-open-r" })
            assertFalse(render.entities.any { it.id == "gate-door-l" })
        }
    }

    @Test
    fun `reset restores the opening state after progress`() {
        assumeJolt()

        RpgWorld().use { world ->
            val simulation = RpgDemoSimulation(world)
            world.debugOpenPostern()
            world.debugTeleport(0f, RpgLayout.GATE_INTERACT_Z)
            simulation.stepTick()
            assertTrue(simulation.currentSnapshot().questStep > 1)

            simulation.handleCommand(command("rpg-reset", reset = true))
            simulation.stepTick()
            val reset = simulation.currentSnapshot()
            assertEquals(1, reset.questStep)
            assertFalse(reset.posternOpen)
            assertEquals(RpgWorld.MAX_HEALTH, reset.health)
            assertEquals(RpgLayout.PLAYER_START_Z, reset.playerPosition.z, 0.2f)
            assertNull(reset.interactionPrompt)
            val render = assertNotNull(simulation.lastRenderSnapshot())
            assertTrue(render.entities.any { it.id == "postern-door" })
        }
    }

    @Test
    fun `mapper derives compass heading and relative objective bearing`() {
        assumeJolt()

        RpgWorld().use { world ->
            val simulation = RpgDemoSimulation(world)
            simulation.stepTick()
            // Turn 90 degrees to the right: +X is clockwise from +Z.
            simulation.handleCommand(
                command(
                    "rpg-turn",
                    lookYaw = Math.toRadians(90.0) / RpgWorld.LOOK_SENSITIVITY.toDouble(),
                ),
            )
            simulation.stepTick()
            val snapshot = simulation.lastRenderSnapshot()
            val hud = assertNotNull(snapshot?.rpgHud)
            assertEquals(90.0, hud.compassHeading, 0.01)
            assertEquals(-90.0, hud.objectiveBearing, 0.01)
        }
    }
}
