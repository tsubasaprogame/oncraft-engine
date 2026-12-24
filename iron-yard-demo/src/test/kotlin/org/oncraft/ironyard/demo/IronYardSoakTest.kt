package org.oncraft.ironyard.demo

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Soak test of deterministic simulation + presentation + dynamic-mesh tracker.
 *
 * Drives a full 90 simulated seconds (5400 ticks at 60 Hz) mixing race heats,
 * crash tests, part detachments, barrel explosions, car switches and constant
 * tuning changes. Verifies finiteness, bounded queues/tracker size, unique
 * dynamic mesh ids per frame and JSON contract encodability on sampled frames.
 */
class IronYardSoakTest {
    @Test
    fun `90 simulated seconds of mixed derby action stay bounded and finite`() {
        val host = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = host.simulation
        var sequenceSeen = -1L
        var racingTicks = 0
        var maxBuiltMeshes = 0
        var lastTrackerCount = 0
        var trackerPlateauSamples = 0

        val wallStart = System.nanoTime()

        fun driveInput(keys: List<String>, cmdIndex: Int, action: String? = null) {
            val ack = host.handleCommand(
                RenderCommand(
                    commandId = "soak-$cmdIndex",
                    kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                    ironYardKeys = keys,
                    ironYardAction = action,
                ),
            )
            assertTrue(ack.accepted, "command rejected: ${ack.code}")
        }

        for (tick in 1..5400) {
            // Mode choreography every ~5 seconds of simulation time.
            if (tick % 300 == 1) {
                when ((tick / 300) % 6) {
                    0 -> if (sim.state == IronYardSimulation.State.MENU) driveInput(emptyList(), tick, "go")
                    1 -> {
                        if (sim.state == IronYardSimulation.State.MENU) {
                            driveInput(emptyList(), tick, "test")
                        }
                    }
                    2 -> {
                        if (sim.state == IronYardSimulation.State.PAUSED) driveInput(emptyList(), tick, "again")
                        else if (sim.state == IronYardSimulation.State.PLAYING) driveInput(emptyList(), tick, "pause")
                    }
                    3 -> driveInput(emptyList(), tick, "back")
                    4 -> driveInput(emptyList(), tick, "go")
                    5 -> driveInput(emptyList(), tick, "strike")
                }
            }

            // Tuning churn while in shop: rebuild all geometry-heavy categories often.
            if (tick % 15 == 0 && sim.state == IronYardSimulation.State.MENU && sim.mode == IronYardSimulation.Mode.SHOP) {
                val cat = (tick / 15) % 12 + 1
                val opt = (tick / 15) % 10
                driveInput(emptyList(), tick, "tune:$cat:$opt")
            }

            // Driving input in races.
            if (sim.state == IronYardSimulation.State.PLAYING) {
                racingTicks++
                val steerKeys = if (tick % 40 < 20) listOf("KeyW", "KeyA") else listOf("KeyW", "KeyD")
                val keys = if (tick % 60 < 20) steerKeys + "ShiftLeft" else steerKeys
                if (tick % 5 == 0) driveInput(keys, tick)
            }

            val snap: RenderSnapshot? = host.stepTick()
            if (snap != null) {
                assertTrue(snap.sequence > sequenceSeen, "sequence must increase")
                sequenceSeen = snap.sequence

                val scene = snap.ironYardScene
                val meshes = scene?.meshes.orEmpty()
                if (meshes.isNotEmpty()) {
                    val ids = meshes.map { it.id }
                    assertEquals(ids.size, ids.toSet().size, "duplicate dynamic mesh id in snapshot seq=${snap.sequence}")
                }
                maxBuiltMeshes = maxOf(maxBuiltMeshes, meshes.count { it.id in 1000..999999 })

                for (o in scene?.objects.orEmpty()) {
                    assertTrue(
                        o.position.x.isFinite() && o.position.y.isFinite() && o.position.z.isFinite() &&
                            o.rotation.x.isFinite() && o.rotation.y.isFinite() && o.rotation.z.isFinite() &&
                            o.scale.x.isFinite() && o.scale.y.isFinite() && o.scale.z.isFinite(),
                        "non-finite object pose at tick $tick index ${o.index}",
                    )
                }
                for (m in meshes) {
                    assertTrue(m.position.x.isFinite() && m.rotation.x.isFinite(), "non-finite dynamic mesh pose")
                }
                val hud = snap.ironYardHud!!
                assertTrue(hud.hpFraction.isFinite() && hud.nos.isFinite() && hud.angleDegrees.isFinite())
                assertTrue(hud.sound.size <= 32, "sound cap exceeded: ${hud.sound.size}")
                assertTrue(sim.soundEvents.size <= 256, "soundEvents backlog must stay bounded: ${sim.soundEvents.size}")

                if (tick % 60 == 0) {
                    val count = host.presentation.meshTracker.allocatedCount
                    if (count == lastTrackerCount) trackerPlateauSamples++ else trackerPlateauSamples = 0
                    lastTrackerCount = count
                    assertTrue(count < 2000, "mesh tracker id map grew unexpectedly to $count")
                }
                if (tick % 25 == 0) {
                    // Sampled wire round-trip proves contract encodability under load.
                    val json = RenderJson.encode(snap)
                    val decoded = RenderJson.decodeServerMessage(json) as RenderSnapshot
                    assertEquals(snap.sequence, decoded.sequence)
                }
            }
        }

        val elapsedMs = (System.nanoTime() - wallStart) / 1_000_000
        println("IRON YARD soak: 5400 ticks in ${elapsedMs} ms, racingTicks=$racingTicks, maxBuiltMeshes=$maxBuiltMeshes, finalTrackerIds=$lastTrackerCount")
        assertTrue(racingTicks > 600, "scenario must spend real time in active races, got $racingTicks")
        assertTrue(maxBuiltMeshes > 0, "scenario must produce built tuning meshes")
    }
}
